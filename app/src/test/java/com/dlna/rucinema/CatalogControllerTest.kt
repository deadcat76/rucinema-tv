package com.dlna.rucinema

import com.dlna.rucinema.data.EnrichedTopicMeta
import com.dlna.rucinema.data.model.CinemaCollection
import com.dlna.rucinema.data.model.ContentType
import com.dlna.rucinema.data.model.ForumCategory
import com.dlna.rucinema.data.model.ForumSection
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.ui.CatalogController
import com.dlna.rucinema.ui.CatalogUiState
import com.dlna.rucinema.ui.TvNavTab
import com.dlna.rucinema.ui.screens.CollectionShelfState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogControllerTest {

    private val moviesCol = CinemaCollection("hot_new_movies", "Новинки", "sub", "HD", ContentType.MOVIES, listOf("313"))
    private val seriesCol = CinemaCollection("foreign_series", "Сериалы", "sub", "HD", ContentType.SERIES, listOf("1803"))
    private val animCol = CinemaCollection("animation_anime", "Аниме", "sub", "HD", ContentType.ANIMATION, listOf("2343"))
    private val docsCol = CinemaCollection("documentaries", "Док", "sub", "HD", ContentType.DOCS, listOf("314"))

    private val release1 = ReleaseItem("101", "Дюна [2026, 2160p]", "Дюна", year = "2026", seeders = 300)
    private val release2 = ReleaseItem("102", "Сёгун [2026, 1080p]", "Сёгун", year = "2026", seeders = 220, isSeries = true)

    private class Harness {
        val enrichedMeta = MutableStateFlow<Map<String, EnrichedTopicMeta>>(emptyMap())
        val state = MutableStateFlow(CatalogUiState())
        var syncLoggedInCalls = 0
        var indexLoader: suspend () -> Pair<List<ForumCategory>, List<CinemaCollection>> = { emptyList<ForumCategory>() to emptyList() }
        var collectionLoader: suspend (CinemaCollection) -> List<ReleaseItem> = { emptyList() }
        var forumLoader: suspend (String) -> List<ReleaseItem> = { emptyList() }
        var searchLoader: suspend (String) -> List<ReleaseItem> = { emptyList() }
        var detailsLoader: suspend (String, ReleaseItem) -> TopicDetails = { _, fallback ->
            TopicDetails(fallback, null, emptyList(), "Описание", emptyList(), null, null, null)
        }
        val prefetched = mutableListOf<String>()

        val controller = CatalogController(
            enrichedMeta = enrichedMeta,
            readCatalogState = { state.value },
            updateCatalogState = { transform -> state.value = transform(state.value) },
            onSyncLoggedInFlag = { syncLoggedInCalls++ },
            forumBaseUrl = { "https://rutracker.org/forum" },
            loadIndexAndCollections = { indexLoader() },
            loadCollectionReleases = { collectionLoader(it) },
            loadForumSection = { forumLoader(it) },
            searchReleases = { searchLoader(it) },
            loadTopicDetails = { id, fallback -> detailsLoader(id, fallback) },
            prefetchPoster = { prefetched.add(it.topicId) }
        )
    }

    @Test
    fun loadCatalogPopulatesShelvesAndAutoSelectsCinemaForumSection() = runTest {
        val harness = Harness()
        val cinemaSection = ForumSection("313", "Зарубежное кино HD", "Кино, Видео и ТВ")
        val categories = listOf(
            ForumCategory("c-other", "Музыка", listOf(ForumSection("99", "Рок", "Музыка"))),
            ForumCategory("c-cinema", "Кино, Видео и ТВ", listOf(cinemaSection))
        )
        harness.indexLoader = { categories to listOf(moviesCol, seriesCol) }
        harness.collectionLoader = { col ->
            if (col.id == moviesCol.id) listOf(release1) else listOf(release2)
        }
        harness.forumLoader = { fid ->
            if (fid == "313") listOf(release1) else emptyList()
        }

        harness.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()

        val s = harness.state.value
        assertEquals(1, harness.syncLoggedInCalls)
        assertFalse(s.isGlobalLoading)
        assertNull(s.catalogError)
        assertEquals(2, s.shelves.size)
        assertEquals(listOf(release1), s.shelves[0].items)
        assertEquals(listOf(release2), s.shelves[1].items)
        assertEquals(cinemaSection, s.selectedForumSection)
        assertEquals(listOf(release1), s.forumSectionItems)
        assertFalse(s.isLoadingForumSection)
    }

    @Test
    fun loadCatalogSurfacesIndexAndEmptyShelfErrors() = runTest {
        val indexFailHarness = Harness()
        indexFailHarness.state.value = CatalogUiState(shelves = listOf(CollectionShelfState(moviesCol, isLoading = true)))
        indexFailHarness.indexLoader = { throw IllegalStateException("HTTP 403 Cloudflare") }

        indexFailHarness.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()

        assertFalse(indexFailHarness.state.value.isGlobalLoading)
        assertEquals("HTTP 403 Cloudflare", indexFailHarness.state.value.catalogError)
        assertTrue(indexFailHarness.state.value.shelves.all { !it.isLoading })

        val emptyShelvesHarness = Harness()
        emptyShelvesHarness.indexLoader = { emptyList<ForumCategory>() to listOf(moviesCol, seriesCol) }
        emptyShelvesHarness.collectionLoader = { throw IllegalStateException("Timeout on viewforum") }

        emptyShelvesHarness.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()

        assertFalse(emptyShelvesHarness.state.value.isGlobalLoading)
        assertEquals("Timeout on viewforum", emptyShelvesHarness.state.value.catalogError)
    }

    @Test
    fun posterEnrichmentUpdatesShelvesForumAndSearchForChangedTopics() = runTest {
        val harness = Harness()
        harness.state.value = CatalogUiState(
            shelves = listOf(CollectionShelfState(moviesCol, listOf(release1, release2), isLoading = false)),
            forumSectionItems = listOf(release1),
            searchResults = listOf(release1)
        )

        val job = harness.controller.observePosterEnrichments(
            scope = this,
            dispatcher = StandardTestDispatcher(testScheduler),
            conflateDelayMs = 0L
        )
        harness.enrichedMeta.value = mapOf(
            "101" to EnrichedTopicMeta(
                posterUrl = "https://img.example/101.jpg",
                magnetUri = "magnet:?xt=urn:btih:111",
                ratingKp = "8.5",
                ratingImdb = "8.7"
            )
        )
        testScheduler.advanceUntilIdle()

        val updatedShelfItem = harness.state.value.shelves.single().items.first { it.topicId == "101" }
        assertEquals("https://img.example/101.jpg", updatedShelfItem.posterUrl)
        assertEquals("magnet:?xt=urn:btih:111", updatedShelfItem.magnetUri)
        assertEquals("8.5", updatedShelfItem.ratingKp)
        assertEquals("8.7", updatedShelfItem.ratingImdb)
        assertEquals("https://img.example/101.jpg", harness.state.value.forumSectionItems.single().posterUrl)
        assertEquals("https://img.example/101.jpg", harness.state.value.searchResults.single().posterUrl)
        assertNull(harness.state.value.shelves.single().items.first { it.topicId == "102" }.posterUrl)

        job.cancel()
    }

    @Test
    fun executeSearchIgnoresBlankAndCancelsStaleSearch() = runTest {
        val harness = Harness()
        val firstGate = CompletableDeferred<List<ReleaseItem>>()
        harness.searchLoader = { q ->
            if (q == "old") firstGate.await() else listOf(release2)
        }

        harness.controller.executeSearch(this, "   ")
        assertFalse(harness.state.value.isSearching)

        harness.controller.executeSearch(this, "old")
        testScheduler.runCurrent()
        assertTrue(harness.state.value.isSearching)

        harness.controller.executeSearch(this, "new")
        testScheduler.advanceUntilIdle()
        firstGate.complete(listOf(release1))
        testScheduler.advanceUntilIdle()

        assertFalse(harness.state.value.isSearching)
        assertEquals(listOf(release2), harness.state.value.searchResults)
    }

    @Test
    fun openAndCloseReleaseDetailsCancelsInFlightLoadAndSurfacesErrors() = runTest {
        val harness = Harness()
        val gate = CompletableDeferred<TopicDetails>()
        harness.detailsLoader = { id, fallback ->
            when (id) {
                "101" -> gate.await()
                "err" -> throw IllegalStateException("Topic unavailable")
                else -> TopicDetails(fallback.copy(ratingKp = "8.9"), "https://img/p.jpg", emptyList(), "Desc", emptyList(), null, null, null)
            }
        }

        // Open then close before load finishes -> cancelled load must not reopen details.
        harness.controller.openReleaseDetails(this, release1)
        testScheduler.runCurrent()
        assertTrue(harness.state.value.isLoadingTopicDetails)
        harness.controller.closeReleaseDetails()
        gate.complete(TopicDetails(release1, null, emptyList(), "Late", emptyList(), null, null, null))
        testScheduler.advanceUntilIdle()
        assertNull(harness.state.value.selectedReleaseForDetails)
        assertNull(harness.state.value.activeTopicDetails)

        // Error case
        harness.controller.openReleaseDetails(this, release1.copy(topicId = "err"))
        testScheduler.advanceUntilIdle()
        assertFalse(harness.state.value.isLoadingTopicDetails)
        assertEquals("Topic unavailable", harness.state.value.topicDetailsError)

        // Success case
        harness.controller.openReleaseDetails(this, release2)
        testScheduler.advanceUntilIdle()
        assertFalse(harness.state.value.isLoadingTopicDetails)
        assertNotNull(harness.state.value.activeTopicDetails)
        assertEquals("8.9", harness.state.value.selectedReleaseForDetails?.ratingKp)
    }

    @Test
    fun selectForumSectionCancelsPreviousSlowSection() = runTest {
        val harness = Harness()
        val slowGate = CompletableDeferred<List<ReleaseItem>>()
        harness.forumLoader = { fid ->
            if (fid == "1") slowGate.await() else listOf(release2)
        }

        harness.controller.selectForumSection(this, ForumSection("1", "Slow", "Кино"))
        testScheduler.runCurrent()
        harness.controller.selectForumSection(this, ForumSection("2", "Fast", "Кино"))
        testScheduler.advanceUntilIdle()
        slowGate.complete(listOf(release1))
        testScheduler.advanceUntilIdle()

        assertEquals("2", harness.state.value.selectedForumSection?.forumId)
        assertEquals(listOf(release2), harness.state.value.forumSectionItems)
        assertFalse(harness.state.value.isLoadingForumSection)
    }

    @Test
    fun shelvesForTabFiltersMoviesSeriesAndAnimationCorrectly() {
        val harness = Harness()
        val all = listOf(moviesCol, seriesCol, animCol, docsCol).map { CollectionShelfState(it, isLoading = false) }

        assertEquals(listOf("hot_new_movies"), harness.controller.shelvesForTab(TvNavTab.MOVIES, all).map { it.collection.id })
        assertEquals(
            listOf("foreign_series", "animation_anime"),
            harness.controller.shelvesForTab(TvNavTab.SERIES, all).map { it.collection.id }
        )
        assertEquals(4, harness.controller.shelvesForTab(TvNavTab.HOME, all).size)
    }

    @Test
    fun cancelledShelfKeepsData() = runTest {
        val h = Harness()
        h.indexLoader = { emptyList<ForumCategory>() to listOf(moviesCol) }
        h.collectionLoader = { listOf(release1) }
        h.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()
        h.collectionLoader = { kotlinx.coroutines.awaitCancellation() }
        h.controller.loadCatalog(this)
        testScheduler.runCurrent()
        h.indexLoader = { error("Offline") }
        h.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(release1), h.state.value.shelves.single().items)
    }
    @Test
    fun failedShelfKeepsDataButSuccessfulEmptyResponseClearsIt() = runTest {
        val h = Harness()
        h.indexLoader = { emptyList<ForumCategory>() to listOf(moviesCol) }
        h.collectionLoader = { listOf(release1) }
        h.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()
        h.collectionLoader = { error("Offline") }
        h.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(release1), h.state.value.shelves.single().items)
        h.collectionLoader = { emptyList() }
        h.controller.loadCatalog(this)
        testScheduler.advanceUntilIdle()
        assertTrue(h.state.value.shelves.single().items.isEmpty())
    }
}
