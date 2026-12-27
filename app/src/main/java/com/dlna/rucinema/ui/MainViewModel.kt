package com.dlna.rucinema.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dlna.rucinema.RuCinemaApp
import com.dlna.rucinema.data.model.AppSettings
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

    private val catalogController = CatalogController(
        enrichedMeta = ruTrackerRepository.enrichedMeta,
        readCatalogState = {
            val s = _uiState.value
            CatalogUiState(
                shelves = s.shelves,
                forumCategories = s.forumCategories,
                selectedForumSection = s.selectedForumSection,
                forumSectionItems = s.forumSectionItems,
                isLoadingForumSection = s.isLoadingForumSection,
                isGlobalLoading = s.isGlobalLoading,
                catalogError = s.catalogError,
                searchQuery = s.searchQuery,
                searchResults = s.searchResults,
                isSearching = s.isSearching,
                selectedReleaseForDetails = s.selectedReleaseForDetails,
                activeTopicDetails = s.activeTopicDetails,
                isLoadingTopicDetails = s.isLoadingTopicDetails,
                topicDetailsError = s.topicDetailsError
            )
        },
        updateCatalogState = { transform ->
            _uiState.update { state ->
                val next = transform(
                    CatalogUiState(
                        shelves = state.shelves,
                        forumCategories = state.forumCategories,
                        selectedForumSection = state.selectedForumSection,
                        forumSectionItems = state.forumSectionItems,
                        isLoadingForumSection = state.isLoadingForumSection,
                        isGlobalLoading = state.isGlobalLoading,
                        catalogError = state.catalogError,
                        searchQuery = state.searchQuery,
                        searchResults = state.searchResults,
                        isSearching = state.isSearching,
                        selectedReleaseForDetails = state.selectedReleaseForDetails,
                        activeTopicDetails = state.activeTopicDetails,
                        isLoadingTopicDetails = state.isLoadingTopicDetails,
                        topicDetailsError = state.topicDetailsError
                    )
                )
                state.copy(
                    shelves = next.shelves,
                    forumCategories = next.forumCategories,
                    selectedForumSection = next.selectedForumSection,
                    forumSectionItems = next.forumSectionItems,
                    isLoadingForumSection = next.isLoadingForumSection,
                    isGlobalLoading = next.isGlobalLoading,
                    catalogError = next.catalogError,
                    searchQuery = next.searchQuery,
                    searchResults = next.searchResults,
                    isSearching = next.isSearching,
                    selectedReleaseForDetails = next.selectedReleaseForDetails,
                    activeTopicDetails = next.activeTopicDetails,
                    isLoadingTopicDetails = next.isLoadingTopicDetails,
                    topicDetailsError = next.topicDetailsError
                )
            }
        },
        onSyncLoggedInFlag = {
            _uiState.update { it.copy(isLoggedIn = networkManager.hasActiveSession()) }
        },
        forumBaseUrl = { settingsRepository.settings.value.forumBaseUrl },
        loadIndexAndCollections = ruTrackerRepository::loadIndexAndCollections,
        loadCollectionReleases = ruTrackerRepository::loadCollectionReleases,
        loadForumSection = ruTrackerRepository::loadForumSection,
        searchReleases = ruTrackerRepository::search,
        loadTopicDetails = ruTrackerRepository::loadTopicDetails,
        prefetchPoster = ruTrackerRepository::requestPosterPrefetch
    )

    private var remoteJob: Job? = null

    init {
        catalogController.observePosterEnrichments(viewModelScope)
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
        catalogController.loadCatalog(viewModelScope)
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
        catalogController.requestPosterPrefetch(item)
    }

    fun selectForumSection(section: ForumSection) {
        catalogController.selectForumSection(viewModelScope, section)
    }

    fun updateSearchQuery(query: String) {
        catalogController.updateSearchQuery(query)
    }

    fun executeSearch(query: String) {
        catalogController.executeSearch(viewModelScope, query)
    }

    fun openReleaseDetails(item: ReleaseItem) {
        catalogController.openReleaseDetails(viewModelScope, item)
    }

    fun closeReleaseDetails() {
        catalogController.closeReleaseDetails()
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
        return catalogController.shelvesForTab(tab, allShelves)
    }

    override fun onCleared() {
        remoteJob?.cancel()
        streamCoordinator.stopSession()
        super.onCleared()
    }
}
