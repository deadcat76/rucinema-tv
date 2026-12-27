package com.dlna.rucinema.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dlna.rucinema.RuCinemaApp
import com.dlna.rucinema.data.EnrichedTopicMeta
import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.ContentType
import com.dlna.rucinema.data.model.ForumCategory
import com.dlna.rucinema.data.model.ForumSection
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.data.parser.RuTrackerHtmlParser
import com.dlna.rucinema.network.LoginResult
import com.dlna.rucinema.remote.PhoneRemoteCommand
import com.dlna.rucinema.remote.PhoneRemoteSession
import com.dlna.rucinema.ui.screens.CollectionShelfState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

enum class TvNavTab(val title: String) {
    HOME("Главная"),
    MOVIES("Фильмы"),
    SERIES("Сериалы"),
    FORUMS("Разделы"),
    SEARCH("Поиск"),
    FAVORITES("Избранное"),
    SETTINGS("Настройки")
}

data class ExternalPlayerRequest(
    val streamUrl: String,
    val title: String,
    val fileName: String,
    val resumePositionMs: Long
)

data class CinemaUiState(
    val currentTab: TvNavTab = TvNavTab.HOME,
    val shelves: List<CollectionShelfState> = emptyList(),
    val forumCategories: List<ForumCategory> = emptyList(),
    val selectedForumSection: ForumSection? = null,
    val forumSectionItems: List<ReleaseItem> = emptyList(),
    val isLoadingForumSection: Boolean = false,
    val qualityFilter: String? = null,
    val isGlobalLoading: Boolean = true,
    val catalogError: String? = null,
    val searchQuery: String = "",
    val searchResults: List<ReleaseItem> = emptyList(),
    val isSearching: Boolean = false,
    val selectedReleaseForDetails: ReleaseItem? = null,
    val activeTopicDetails: TopicDetails? = null,
    val isLoadingTopicDetails: Boolean = false,
    val topicDetailsError: String? = null,
    val activePlayingRelease: ReleaseItem? = null,
    val openInBuiltInPlayerWhenReady: Boolean = true,
    val isPlayerFullscreenOpen: Boolean = false,
    val browserOverlayUrl: String? = null,
    val browserPrefillUsername: String = "",
    val browserAutoCloseOnLogin: Boolean = false,
    val isLoggedIn: Boolean = false,
    val isLoggingIn: Boolean = false,
    val isRefreshingProfile: Boolean = false,
    val settingsStatusBanner: String? = null,
    val cacheSizeFormatted: String = "0 МБ",
    val phoneRemoteStatus: String = "Запуск пульта…",
    val qrCodeBitmap: Bitmap? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as RuCinemaApp
    val settingsRepository = app.settingsRepository
    private val networkManager = app.networkManager
    private val ruTrackerRepository = app.ruTrackerRepository
    val streamCoordinator = app.streamCoordinator

    private val _uiState = MutableStateFlow(
        CinemaUiState(
            isLoggedIn = networkManager.hasActiveSession(),
            shelves = RuTrackerHtmlParser.defaultCollections.map { CollectionShelfState(it, isLoading = true) }
        )
    )
    val uiState: StateFlow<CinemaUiState> = _uiState.asStateFlow()

    private val playbackController = PlaybackController(
        sessionState = streamCoordinator.state,
        settings = settingsRepository.settings,
        history = settingsRepository.history,
        readPlaybackState = {
            val s = _uiState.value
            PlaybackUiState(
                activePlayingRelease = s.activePlayingRelease,
                openInBuiltInPlayerWhenReady = s.openInBuiltInPlayerWhenReady,
                isPlayerFullscreenOpen = s.isPlayerFullscreenOpen
            )
        },
        updatePlaybackState = { transform ->
            _uiState.update { state ->
                val next = transform(
                    PlaybackUiState(
                        activePlayingRelease = state.activePlayingRelease,
                        openInBuiltInPlayerWhenReady = state.openInBuiltInPlayerWhenReady,
                        isPlayerFullscreenOpen = state.isPlayerFullscreenOpen
                    )
                )
                state.copy(
                    activePlayingRelease = next.activePlayingRelease,
                    openInBuiltInPlayerWhenReady = next.openInBuiltInPlayerWhenReady,
                    isPlayerFullscreenOpen = next.isPlayerFullscreenOpen
                )
            }
        },
        startStream = { topicId, title, magnetUri, torrentDownloadUrl, posterUrl, refererUrl, preferredFileIndex ->
            streamCoordinator.startStream(
                title = title,
                magnetUri = magnetUri,
                torrentDownloadUrl = torrentDownloadUrl,
                posterUrl = posterUrl,
                refererUrl = refererUrl,
                topicId = topicId,
                preferredFileIndex = preferredFileIndex
            )
        },
        selectEpisodeOrFile = streamCoordinator::selectEpisodeOrFile,
        stopStream = streamCoordinator::stopSession,
        recordWatchProgress = settingsRepository::recordWatchProgress,
        loadTopicDetails = ruTrackerRepository::loadTopicDetails,
        onFallbackOpenDetails = ::openReleaseDetails,
        onCacheSizeDirty = ::refreshCacheSize
    )

    val externalPlayerEvents: SharedFlow<ExternalPlayerRequest> = playbackController.externalPlayerEvents

    private var remoteJob: Job? = null
    private var detailJob: Job? = null
    private var searchJob: Job? = null
    private var catalogLoadJob: Job? = null

    init {
        observePosterEnrichments()
        playbackController.observeSession(viewModelScope)
        refreshCacheSize()
        if (networkManager.hasActiveSession()) {
            refreshUserProfile(silent = true)
        }
        loadCatalogFromRuTracker()
    }

    fun setRemoteVisible(visible: Boolean) {
        remoteJob?.cancel()
        remoteJob = null
        _uiState.update { it.copy(phoneRemoteStatus = "Запуск пульта…", qrCodeBitmap = null) }
        if (visible) remoteJob = viewModelScope.launch {
            PhoneRemoteSession(settingsRepository, ::handlePhoneRemoteCommand).serve { status, qr ->
                _uiState.update { it.copy(phoneRemoteStatus = status, qrCodeBitmap = qr) }
            }
        }
    }

    private fun handlePhoneRemoteCommand(cmd: PhoneRemoteCommand) {
        viewModelScope.launch {
            when (cmd) {
                is PhoneRemoteCommand.OpenTopicOrSearch -> {
                    val topicMatch = Regex("""viewtopic\.php\?t=(\d+)""").find(cmd.queryOrUrl)?.groupValues?.getOrNull(1)
                        ?: cmd.queryOrUrl.takeIf { it.all(Char::isDigit) && it.length in 5..9 }
                    if (topicMatch != null) {
                        val stub = ReleaseItem(
                            topicId = topicMatch,
                            rawTitle = "Загрузка раздачи #$topicMatch...",
                            cleanTitle = "Раздача #$topicMatch"
                        )
                        openReleaseDetails(stub)
                    } else {
                        selectTab(TvNavTab.SEARCH)
                        updateSearchQuery(cmd.queryOrUrl)
                        executeSearch(cmd.queryOrUrl)
                    }
                }

                is PhoneRemoteCommand.PlayDirectMagnet -> {
                    playbackController.playDirectMagnet(cmd.title, cmd.magnetUri)
                }

                is PhoneRemoteCommand.LoginRequested -> {
                    loginToRuTracker(cmd.username, cmd.password)
                }

                PhoneRemoteCommand.ReloadCatalog -> {
                    _uiState.update {
                        it.copy(
                            isLoggedIn = networkManager.hasActiveSession(),
                            settingsStatusBanner = "Настройки получены со смартфона! Обновляем подборки..."
                        )
                    }
                    loadCatalogFromRuTracker()
                }
            }
        }
    }

    private fun observePosterEnrichments() {
        viewModelScope.launch(Dispatchers.Default) {
            var previous = emptyMap<String, EnrichedTopicMeta>()
            ruTrackerRepository.enrichedMeta.collect { metaMap ->
                val changed = metaMap.filter { (id, value) -> previous[id] != value }
                previous = metaMap
                if (changed.isEmpty()) return@collect
                _uiState.update { state ->
                    state.copy(
                        shelves = state.shelves.map { shelf ->
                            if (shelf.items.none { it.topicId in changed }) shelf
                            else shelf.copy(items = shelf.items.map { applyMeta(it, changed) })
                        },
                        forumSectionItems = state.forumSectionItems.map { applyMeta(it, changed) },
                        searchResults = state.searchResults.map { applyMeta(it, changed) },
                    )
                }
                kotlinx.coroutines.delay(160) // Conflate bursts of poster updates.
            }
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

    fun openBrowserVerification(
        targetPath: String = "viewforum.php?f=252",
        prefillUsername: String = "",
        autoCloseOnLogin: Boolean = false
    ) {
        val url = "${settingsRepository.settings.value.forumBaseUrl}/$targetPath"
        _uiState.update {
            it.copy(
                browserOverlayUrl = url,
                browserPrefillUsername = prefillUsername,
                browserAutoCloseOnLogin = autoCloseOnLogin
            )
        }
    }

    fun onBrowserLoggedInUserDetected(username: String) {
        if (username.isNotBlank()) {
            networkManager.syncSessionFromWebView()
            settingsRepository.updateSettings { it.copy(rutrackerUsername = username) }
            _uiState.update {
                it.copy(
                    isLoggedIn = true,
                    settingsStatusBanner = "✓ Аккаунт $username закреплён в приложении"
                )
            }
            refreshUserProfile(silent = true)
        }
    }

    fun closeBrowserOverlay(reloadAfterClose: Boolean) {
        val active = networkManager.hasActiveSession()
        _uiState.update {
            it.copy(
                browserOverlayUrl = null,
                isLoggedIn = active
            )
        }
        if (active) {
            refreshUserProfile(silent = true)
        }
        if (reloadAfterClose) {
            loadCatalogFromRuTracker()
        }
    }

    fun refreshUserProfile(silent: Boolean = false) {
        if (!silent) {
            _uiState.update {
                it.copy(
                    isRefreshingProfile = true,
                    settingsStatusBanner = "Синхронизация профиля RuTracker..."
                )
            }
        }
        viewModelScope.launch {
            runCatching { ruTrackerRepository.fetchAndCacheUserProfile() }
                .onSuccess { profile ->
                    if (profile != null) {
                        _uiState.update {
                            it.copy(
                                isLoggedIn = true,
                                isRefreshingProfile = false,
                                settingsStatusBanner = if (silent) it.settingsStatusBanner else "✓ Статистика профиля ${profile.username} обновлена"
                            )
                        }
                    } else {
                        _uiState.update { it.copy(isRefreshingProfile = false) }
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isRefreshingProfile = false,
                            settingsStatusBanner = if (silent) it.settingsStatusBanner else "Не удалось обновить профиль: ${err.localizedMessage}"
                        )
                    }
                }
        }
    }

    fun loadCatalogFromRuTracker() {
        catalogLoadJob?.cancel()
        catalogLoadJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isGlobalLoading = true,
                    catalogError = null,
                    isLoggedIn = networkManager.hasActiveSession(),
                    shelves = state.shelves.map { it.copy(isLoading = true) }
                )
            }

            // Step 1: Parse https://rutracker.org/forum/index.php to discover live categories & build collections
            val indexResult = runCatching { ruTrackerRepository.loadIndexAndCollections() }
            val (categories, collections) = indexResult.getOrElse { err ->
                _uiState.update {
                    it.copy(
                        isGlobalLoading = false,
                        catalogError = err.localizedMessage ?: "Ошибка подключения к ${settingsRepository.settings.value.forumBaseUrl}",
                        shelves = it.shelves.map { s -> s.copy(isLoading = false) }
                    )
                }
                return@launch
            }

            _uiState.update { state ->
                state.copy(
                    forumCategories = categories,
                    shelves = collections.map { col ->
                        val prevItems = state.shelves.firstOrNull { it.collection.id == col.id }?.items.orEmpty()
                        CollectionShelfState(collection = col, items = prevItems, isLoading = true)
                    }
                )
            }

            // Step 2: Load each collection shelf concurrently and track errors if all shelves fail (e.g. Cloudflare 403 on viewforum.php)
            var firstShelfError: Throwable? = null
            collections.map { collection ->
                async {
                    val result = runCatching {
                        ruTrackerRepository.loadCollectionReleases(collection)
                    }
                    result.exceptionOrNull()?.let { err ->
                        if (firstShelfError == null) firstShelfError = err
                    }
                    val releases = result.getOrDefault(emptyList())

                    _uiState.update { state ->
                        val updatedShelves = state.shelves.map { shelf ->
                            if (shelf.collection.id == collection.id) {
                                shelf.copy(items = releases, isLoading = false)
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

            // If every single shelf came back empty, surface the exact error instead of leaving an empty screen!
            _uiState.update { state ->
                val allEmpty = state.shelves.all { it.items.isEmpty() }
                if (allEmpty) {
                    state.copy(
                        isGlobalLoading = false,
                        catalogError = firstShelfError?.localizedMessage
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

            if (firstSection != null && _uiState.value.selectedForumSection == null) {
                selectForumSection(firstSection)
            }
        }
    }

    fun selectTab(tab: TvNavTab) {
        if (tab == TvNavTab.SETTINGS) {
            refreshCacheSize()
        }
        _uiState.update { it.copy(currentTab = tab, qualityFilter = null) }
    }

    fun setQualityFilter(filter: String?) {
        _uiState.update { it.copy(qualityFilter = filter) }
    }

    fun requestPosterPrefetch(item: ReleaseItem) {
        ruTrackerRepository.requestPosterPrefetch(item)
    }

    fun selectForumSection(section: ForumSection) {
        _uiState.update {
            it.copy(selectedForumSection = section, isLoadingForumSection = true)
        }
        viewModelScope.launch {
            val releases = runCatching {
                ruTrackerRepository.loadForumSection(section.forumId)
            }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(forumSectionItems = releases, isLoadingForumSection = false)
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun executeSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        _uiState.update { it.copy(isSearching = true) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val results = runCatching { ruTrackerRepository.search(trimmed) }.getOrDefault(emptyList())
            if (!isActive) return@launch
            _uiState.update {
                it.copy(searchResults = results, isSearching = false)
            }
        }
    }

    fun openReleaseDetails(item: ReleaseItem) {
        _uiState.update {
            it.copy(
                selectedReleaseForDetails = item,
                activeTopicDetails = null,
                isLoadingTopicDetails = true,
                topicDetailsError = null
            )
        }
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            runCatching { ruTrackerRepository.loadTopicDetails(item.topicId, item) }
                .onSuccess { details ->
                    if (!isActive) return@onSuccess
                    _uiState.update {
                        it.copy(
                            selectedReleaseForDetails = details.release,
                            activeTopicDetails = details,
                            isLoadingTopicDetails = false
                        )
                    }
                }
                .onFailure { err ->
                    if (!isActive) return@onFailure
                    _uiState.update {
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
        _uiState.update {
            it.copy(
                selectedReleaseForDetails = null,
                activeTopicDetails = null,
                isLoadingTopicDetails = false,
                topicDetailsError = null
            )
        }
    }

    fun quickPlayFromHero(item: ReleaseItem) {
        playbackController.quickPlayFromHero(viewModelScope, item)
    }

    fun startPlaybackFromDetails(
        details: TopicDetails,
        useBuiltInPlayer: Boolean,
        preferredFileIndex: Int?
    ) {
        playbackController.startPlaybackFromDetails(details, useBuiltInPlayer, preferredFileIndex)
    }

    fun selectEpisodeToPlay(file: TorrentVideoFile) {
        playbackController.selectEpisodeToPlay(file)
    }

    fun openCurrentStreamInExternalPlayer(currentPositionMs: Long) {
        playbackController.openCurrentStreamInExternalPlayer(currentPositionMs)
    }

    fun savePlaybackProgress(file: TorrentVideoFile, positionMs: Long, durationMs: Long) {
        playbackController.savePlaybackProgress(file, positionMs, durationMs)
    }

    fun exitPlayerAndStopStream() {
        playbackController.exitPlayerAndStopStream()
    }

    fun updateAppSettings(transform: (AppSettings) -> AppSettings) {
        settingsRepository.updateSettings(transform)
        _uiState.update { it.copy(isLoggedIn = networkManager.hasActiveSession()) }
    }

    fun loginToRuTracker(username: String, password: String) {
        if (username.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(settingsStatusBanner = "Введите логин и пароль RuTracker") }
            return
        }
        if (_uiState.value.isLoggingIn) return

        settingsRepository.updateSettings { it.copy(rutrackerUsername = username) }
        _uiState.update {
            it.copy(
                isLoggingIn = true,
                settingsStatusBanner = "Выполняется вход на RuTracker для $username..."
            )
        }
        viewModelScope.launch {
            when (val res = networkManager.login(username, password)) {
                is LoginResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoggingIn = false,
                            isLoggedIn = true,
                            settingsStatusBanner = "✓ Аккаунт ${res.username} закреплён! Загружаем статистику профиля..."
                        )
                    }
                    refreshUserProfile(silent = true)
                    loadCatalogFromRuTracker()
                }
                LoginResult.CloudflareBlocked -> {
                    _uiState.update {
                        it.copy(
                            isLoggingIn = false,
                            settingsStatusBanner = "Cloudflare запросил вход через браузер на этом VPN IP — введите пароль в открывшемся окне."
                        )
                    }
                    openBrowserVerification(
                        targetPath = "login.php",
                        prefillUsername = username,
                        autoCloseOnLogin = true
                    )
                }
                LoginResult.CaptchaRequired -> {
                    _uiState.update {
                        it.copy(
                            isLoggingIn = false,
                            settingsStatusBanner = "RuTracker запросил CAPTCHA — завершите вход в открывшемся окне браузера."
                        )
                    }
                    openBrowserVerification(
                        targetPath = "login.php",
                        prefillUsername = username,
                        autoCloseOnLogin = true
                    )
                }
                is LoginResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoggingIn = false,
                            isLoggedIn = networkManager.hasActiveSession(),
                            settingsStatusBanner = "Ошибка входа: ${res.message}"
                        )
                    }
                }
            }
        }
    }

    fun logoutRuTracker() {
        networkManager.clearSession()
        _uiState.update {
            it.copy(
                isLoggedIn = false,
                settingsStatusBanner = "Вы вышли из аккаунта. Приложение работает в гостевом режиме."
            )
        }
    }

    fun testTorrServerConnection() {
        _uiState.update { it.copy(settingsStatusBanner = "Проверяем подключение к TorrServer...") }
        viewModelScope.launch {
            streamCoordinator.torrServerClient.checkConnection()
                .onSuccess { version ->
                    _uiState.update {
                        it.copy(settingsStatusBanner = "TorrServer успешно подключён ($version)")
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(settingsStatusBanner = "Не удалось связаться с TorrServer: ${err.localizedMessage}")
                    }
                }
        }
    }

    fun clearTorrentCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val freed = streamCoordinator.clearLocalCache()
            val mb = freed / (1024.0 * 1024.0)
            refreshCacheSize()
            _uiState.update {
                it.copy(settingsStatusBanner = String.format("Кэш торрентов очищен (освобождено %.1f МБ)", mb))
            }
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = streamCoordinator.getLocalCacheBytes()
            val formatted = if (bytes >= 1024L * 1024L * 1024L) {
                String.format("%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0))
            } else {
                String.format("%.0f МБ", bytes / (1024.0 * 1024.0))
            }
            _uiState.update { it.copy(cacheSizeFormatted = formatted) }
        }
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

    override fun onCleared() {
        remoteJob?.cancel()
        streamCoordinator.stopSession()
        super.onCleared()
    }
}
