package com.dlna.rucinema.ui

import com.dlna.rucinema.data.EnrichedTopicMeta
import com.dlna.rucinema.data.model.CinemaCollection
import com.dlna.rucinema.data.model.ContentType
import com.dlna.rucinema.data.model.ForumCategory
import com.dlna.rucinema.data.model.ForumSection
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.ui.screens.CollectionShelfState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

internal data class CatalogUiState(
    val shelves: List<CollectionShelfState> = emptyList(),
    val forumCategories: List<ForumCategory> = emptyList(),
    val selectedForumSection: ForumSection? = null,
    val forumSectionItems: List<ReleaseItem> = emptyList(),
    val isLoadingForumSection: Boolean = false,
    val isGlobalLoading: Boolean = true,
    val catalogError: String? = null,
    val searchQuery: String = "",
    val searchResults: List<ReleaseItem> = emptyList(),
    val isSearching: Boolean = false,
    val selectedReleaseForDetails: ReleaseItem? = null,
    val activeTopicDetails: TopicDetails? = null,
    val isLoadingTopicDetails: Boolean = false,
    val topicDetailsError: String? = null
)

/**
 * Coordinates RuTracker catalog loading, forum section browsing, search, topic details,
 * and conflated poster metadata enrichment independently of AndroidViewModel.
 */
internal class CatalogController(
    private val enrichedMeta: StateFlow<Map<String, EnrichedTopicMeta>>,
    private val readCatalogState: () -> CatalogUiState,
    private val updateCatalogState: ((CatalogUiState) -> CatalogUiState) -> Unit,
    private val onSyncLoggedInFlag: () -> Unit,
    private val forumBaseUrl: () -> String,
    private val loadIndexAndCollections: suspend () -> Pair<List<ForumCategory>, List<CinemaCollection>>,
    private val loadCollectionReleases: suspend (CinemaCollection) -> List<ReleaseItem>,
    private val loadForumSection: suspend (forumId: String) -> List<ReleaseItem>,
    private val searchReleases: suspend (query: String) -> List<ReleaseItem>,
    private val loadTopicDetails: suspend (topicId: String, fallback: ReleaseItem) -> TopicDetails,
    private val prefetchPoster: (ReleaseItem) -> Unit
) {
    private var catalogLoadJob: Job? = null
    private var forumSectionJob: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null

    fun observePosterEnrichments(
        scope: CoroutineScope,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        conflateDelayMs: Long = 160L
    ): Job = scope.launch(dispatcher) {
        var previous = emptyMap<String, EnrichedTopicMeta>()
        enrichedMeta.collect { metaMap ->
            val changed = metaMap.filter { (id, value) -> previous[id] != value }
            previous = metaMap
            if (changed.isEmpty()) return@collect
            updateCatalogState { state ->
                state.copy(
                    shelves = state.shelves.map { shelf ->
                        if (shelf.items.none { it.topicId in changed }) shelf
                        else shelf.copy(items = shelf.items.map { applyMeta(it, changed) })
                    },
                    forumSectionItems = state.forumSectionItems.map { applyMeta(it, changed) },
                    searchResults = state.searchResults.map { applyMeta(it, changed) }
                )
            }
            if (conflateDelayMs > 0L) {
                delay(conflateDelayMs) // Conflate bursts of poster updates.
            }
        }
    }

    fun loadCatalog(scope: CoroutineScope) {
        catalogLoadJob?.cancel()
        catalogLoadJob = scope.launch {
            onSyncLoggedInFlag()
            updateCatalogState { state ->
                state.copy(
                    isGlobalLoading = true,
                    catalogError = null,
                    shelves = state.shelves.map { it.copy(isLoading = true) }
                )
            }

            // Step 1: Parse index.php to discover live categories & build collections
            val indexResult = runCatching { loadIndexAndCollections() }
            ensureActive()
            val (categories, collections) = indexResult.getOrElse { err ->
                updateCatalogState {
                    it.copy(
                        isGlobalLoading = false,
                        catalogError = err.localizedMessage ?: "Ошибка подключения к ${forumBaseUrl()}",
                        shelves = it.shelves.map { s -> s.copy(isLoading = false) }
                    )
                }
                return@launch
            }

            updateCatalogState { state ->
                state.copy(
                    forumCategories = categories,
                    shelves = collections.map { col ->
                        val prevItems = state.shelves.firstOrNull { it.collection.id == col.id }?.items.orEmpty()
                        CollectionShelfState(collection = col, items = prevItems, isLoading = true)
                    }
                )
            }

            // Step 2: Load each collection shelf concurrently and track errors if all shelves fail
            val firstShelfError = AtomicReference<Throwable?>(null)
            collections.map { collection ->
                async {
                    val result = runCatching { loadCollectionReleases(collection) }
                    ensureActive()
                    result.exceptionOrNull()?.let { err ->
                        firstShelfError.compareAndSet(null, err)
                    }
                    val releases = result.getOrNull()

                    updateCatalogState { state ->
                        val updatedShelves = state.shelves.map { shelf ->
                            if (shelf.collection.id == collection.id) {
                                shelf.copy(items = releases ?: shelf.items, isLoading = false)
                            } else {
                                shelf
                            }
                        }
                        state.copy(
                            shelves = updatedShelves,
                            isGlobalLoading = updatedShelves.any { it.isLoading }
                        )
                    }
                }
            }.awaitAll()

            // If every single shelf came back empty, surface the exact error instead of leaving an empty screen
            updateCatalogState { state ->
                val allEmpty = state.shelves.all { it.items.isEmpty() }
                if (allEmpty) {
                    state.copy(
                        isGlobalLoading = false,
                        catalogError = firstShelfError.get()?.localizedMessage
                            ?: "Разделы форума вернули пустой список раздач. Возможно, требуется проверка браузера Cloudflare или смена зеркала."
                    )
                } else {
                    state.copy(isGlobalLoading = false)
                }
            }

            // Pre-select first cinema forum section for the "Разделы" tab
            val firstSection = categories.firstOrNull {
                it.title.contains("Кино", ignoreCase = true) || it.title.contains("Сериал", ignoreCase = true)
            }?.sections?.firstOrNull() ?: categories.firstOrNull()?.sections?.firstOrNull()

            if (firstSection != null && readCatalogState().selectedForumSection == null) {
                selectForumSection(scope, firstSection)
            }
        }
    }

    fun selectForumSection(scope: CoroutineScope, section: ForumSection) {
        updateCatalogState {
            it.copy(selectedForumSection = section, isLoadingForumSection = true)
        }
        forumSectionJob?.cancel()
        forumSectionJob = scope.launch {
            val releases = runCatching { loadForumSection(section.forumId) }.getOrDefault(emptyList())
            if (!isActive) return@launch
            updateCatalogState {
                it.copy(forumSectionItems = releases, isLoadingForumSection = false)
            }
        }
    }

    fun updateSearchQuery(query: String) {
        updateCatalogState { it.copy(searchQuery = query) }
    }

    fun executeSearch(scope: CoroutineScope, query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        updateCatalogState { it.copy(isSearching = true) }
        searchJob?.cancel()
        searchJob = scope.launch {
            val results = runCatching { searchReleases(trimmed) }.getOrDefault(emptyList())
            if (!isActive) return@launch
            updateCatalogState {
                it.copy(searchResults = results, isSearching = false)
            }
        }
    }

    fun openReleaseDetails(scope: CoroutineScope, item: ReleaseItem) {
        updateCatalogState {
            it.copy(
                selectedReleaseForDetails = item,
                activeTopicDetails = null,
                isLoadingTopicDetails = true,
                topicDetailsError = null
            )
        }
        detailJob?.cancel()
        detailJob = scope.launch {
            runCatching { loadTopicDetails(item.topicId, item) }
                .onSuccess { details ->
                    if (!isActive) return@onSuccess
                    updateCatalogState {
                        it.copy(
                            selectedReleaseForDetails = details.release,
                            activeTopicDetails = details,
                            isLoadingTopicDetails = false
                        )
                    }
                }
                .onFailure { err ->
                    if (!isActive) return@onFailure
                    updateCatalogState {
                        it.copy(
                            isLoadingTopicDetails = false,
                            topicDetailsError = err.localizedMessage ?: "Не удалось открыть карточку раздачи"
                        )
                    }
                }
        }
    }

    fun closeReleaseDetails() {
        detailJob?.cancel()
        updateCatalogState {
            it.copy(
                selectedReleaseForDetails = null,
                activeTopicDetails = null,
                isLoadingTopicDetails = false,
                topicDetailsError = null
            )
        }
    }

    fun requestPosterPrefetch(item: ReleaseItem) {
        prefetchPoster(item)
    }

    fun shelvesForTab(tab: TvNavTab, allShelves: List<CollectionShelfState>): List<CollectionShelfState> {
        return when (tab) {
            TvNavTab.MOVIES -> allShelves.filter { it.collection.contentType == ContentType.MOVIES }
            TvNavTab.SERIES -> allShelves.filter {
                it.collection.contentType == ContentType.SERIES || it.collection.contentType == ContentType.ANIMATION
            }
            else -> allShelves
        }
    }

    private fun applyMeta(item: ReleaseItem, map: Map<String, EnrichedTopicMeta>): ReleaseItem {
        val m = map[item.topicId] ?: return item
        return item.copy(
            posterUrl = m.posterUrl ?: item.posterUrl,
            magnetUri = m.magnetUri ?: item.magnetUri,
            ratingKp = m.ratingKp ?: item.ratingKp,
            ratingImdb = m.ratingImdb ?: item.ratingImdb
        )
    }
}
