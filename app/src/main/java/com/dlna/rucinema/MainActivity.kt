package com.dlna.rucinema

import com.dlna.rucinema.data.continueWatching
import com.dlna.rucinema.data.recentReleases
import com.dlna.rucinema.data.resumePosition
import android.os.Bundle
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.CompositionLocalProvider
import com.dlna.rucinema.ui.components.LocalDetailsVisible
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.player.CinemaPlayerScreen
import com.dlna.rucinema.player.ExternalPlayerLauncher
import com.dlna.rucinema.torrent.TorrentSessionState
import com.dlna.rucinema.ui.MainViewModel
import com.dlna.rucinema.ui.TvNavTab
import com.dlna.rucinema.ui.components.GlassDockTab
import com.dlna.rucinema.ui.screens.BrowserVerifyOverlay
import com.dlna.rucinema.ui.screens.CinemaShelvesScreen
import com.dlna.rucinema.ui.screens.FavoritesScreen
import com.dlna.rucinema.ui.screens.ForumIndexBrowserScreen
import com.dlna.rucinema.ui.screens.SearchScreen
import com.dlna.rucinema.ui.screens.SettingsScreen
import com.dlna.rucinema.ui.screens.TopicDetailOverlay
import com.dlna.rucinema.ui.screens.TorrentLoadingAndEpisodesOverlay
import com.dlna.rucinema.ui.theme.CinemaColors
import com.dlna.rucinema.ui.theme.RuCinemaTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RuCinemaTheme {
                RuCinemaTvRoot(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun RuCinemaTvRoot(viewModel: MainViewModel) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    val settings by viewModel.settingsRepository.settings.collectAsState()
    val favorites by viewModel.settingsRepository.favorites.collectAsState()
    val progress by viewModel.settingsRepository.history.collectAsState()
    val history = androidx.compose.runtime.remember(progress) { progress.recentReleases() }
    val continuing = remember(progress) { progress.continueWatching() }
    val episodeHistory = remember(progress, uiState.activePlayingRelease?.topicId) {
        progress.filter { it.release.topicId == uiState.activePlayingRelease?.topicId }.associateBy { it.lastFileIndex }
    }
    val userProfile by viewModel.settingsRepository.userProfile.collectAsState()
    val torrentState by viewModel.streamCoordinator.state.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.externalPlayerEvents.collect { req ->
            ExternalPlayerLauncher.launch(
                context = context,
                streamUrl = req.streamUrl,
                title = req.title,
                fileName = req.fileName,
                resumePositionMs = req.resumePositionMs
            )
        }
    }

    // 1. Fullscreen Built-in TV Cinema Video Player
    val tabState = rememberSaveableStateHolder()
    val readyState = torrentState as? TorrentSessionState.Ready
    if (uiState.isPlayerFullscreenOpen && readyState != null) {
        val next = remember(readyState.allFiles, readyState.file.index) {
            val current = readyState.allFiles.indexOfFirst { it.index == readyState.file.index }
            if (current < 0) null else readyState.allFiles.getOrNull(current + 1)
        }
        val resumeMs = uiState.activePlayingRelease?.let { rel ->
            progress.firstOrNull {
                it.release.topicId == rel.topicId && it.lastFileIndex == readyState.file.index
            }?.resumePosition() ?: 0L
        } ?: 0L

        androidx.compose.runtime.key(readyState.streamUrl) {
            CinemaPlayerScreen(
                movieTitle = readyState.title,
                streamUrl = readyState.streamUrl,
                activeFile = readyState.file,
                allFiles = readyState.allFiles,
                episodeHistory = episodeHistory,
                liveStats = readyState.stats,
                initialPositionMs = resumeMs,
                onSwitchEpisode = { nextFile -> viewModel.selectEpisodeToPlay(nextFile) },
                onOpenInExternalPlayer = { posMs -> viewModel.openCurrentStreamInExternalPlayer(posMs) },
                onSaveProgress = { posMs, durMs ->
                    viewModel.savePlaybackProgress(readyState.file, posMs, durMs, next)
                },
                cancelPendingRead = viewModel.streamCoordinator.builtInEngine::cancelPendingRead,
                onExitPlayer = { viewModel.exitPlayerAndStopStream() }
            )
        }
        return
    }

    val selectedTab = remember { FocusRequester() }
    val catalogFocused = remember { androidx.compose.runtime.mutableStateOf(false) }
    val detailsVisible = uiState.selectedReleaseForDetails != null
    LaunchedEffect(Unit) {
        if (uiState.currentTab != TvNavTab.SETTINGS && !detailsVisible) selectedTab.requestFocus()
    }
    androidx.activity.compose.BackHandler(
        enabled = catalogFocused.value && !detailsVisible && uiState.currentTab != TvNavTab.SETTINGS
    ) { selectedTab.requestFocus() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.Background)
    ) {
        Column(Modifier.fillMaxSize()) {
            // 2026 Floating Spatial Glass Top Bar with Center Capsule Dock + Right Account Pill
            TopSpatialNavigationHeader(
                selectedTab = selectedTab,
                currentTab = uiState.currentTab,
                isLoggedIn = uiState.isLoggedIn,
                username = userProfile?.username?.takeIf { it.isNotBlank() } ?: settings.rutrackerUsername,
                userProfile = userProfile,
                onSelectTab = { viewModel.selectTab(it) }
            )

            // Main Active Screen Content
            Box(modifier = Modifier.weight(1f).fillMaxWidth()
                .onFocusChanged { catalogFocused.value = it.hasFocus }
                .focusGroup()) {
                CompositionLocalProvider(LocalDetailsVisible provides detailsVisible) {
                    tabState.SaveableStateProvider(uiState.currentTab.name) {
                        when (uiState.currentTab) {
                            TvNavTab.HOME -> {
                                CinemaShelvesScreen(
                                    shelves = uiState.shelves,
                                    history = continuing,
                                    errorMessage = uiState.catalogError,
                                    isGlobalLoading = uiState.isGlobalLoading,
                                    qualityFilter = null,
                                    onQualityFilterChange = null,
                                    onRequestPrefetch = viewModel::requestPosterPrefetch,
                                    onOpenDetails = viewModel::openReleaseDetails,
                                    onQuickPlay = viewModel::quickPlayFromHero,
                                    onRetry = viewModel::loadCatalogFromRuTracker,
                                    onOpenBrowserVerify = { viewModel.openBrowserVerification() },
                                    onOpenSettings = { viewModel.selectTab(TvNavTab.SETTINGS) }
                                )
                            }

                            TvNavTab.MOVIES, TvNavTab.SERIES -> {
                                CinemaShelvesScreen(
                                    shelves = viewModel.shelvesForTab(uiState.currentTab, uiState.shelves),
                                    history = continuing.filter { it.release.isSeries == (uiState.currentTab == TvNavTab.SERIES) },
                                    errorMessage = uiState.catalogError,
                                    isGlobalLoading = uiState.isGlobalLoading,
                                    qualityFilter = uiState.qualityFilter,
                                    onQualityFilterChange = viewModel::setQualityFilter,
                                    onRequestPrefetch = viewModel::requestPosterPrefetch,
                                    onOpenDetails = viewModel::openReleaseDetails,
                                    onQuickPlay = viewModel::quickPlayFromHero,
                                    onRetry = viewModel::loadCatalogFromRuTracker,
                                    onOpenBrowserVerify = { viewModel.openBrowserVerification() },
                                    onOpenSettings = { viewModel.selectTab(TvNavTab.SETTINGS) }
                                )
                            }

                            TvNavTab.FORUMS -> {
                                ForumIndexBrowserScreen(
                                    categories = uiState.forumCategories,
                                    selectedSection = uiState.selectedForumSection,
                                    sectionItems = uiState.forumSectionItems,
                                    isLoadingSection = uiState.isLoadingForumSection,
                                    onSelectSection = viewModel::selectForumSection,
                                    onRequestPrefetch = viewModel::requestPosterPrefetch,
                                    onOpenDetails = viewModel::openReleaseDetails
                                )
                            }

                            TvNavTab.SEARCH -> {
                                SearchScreen(
                                    query = uiState.searchQuery,
                                    results = uiState.searchResults,
                                    isSearching = uiState.isSearching,
                                    isLoggedIn = uiState.isLoggedIn,
                                    onQueryChange = viewModel::updateSearchQuery,
                                    onExecuteSearch = viewModel::executeSearch,
                                    onRequestPrefetch = viewModel::requestPosterPrefetch,
                                    onOpenDetails = viewModel::openReleaseDetails
                                )
                            }

                            TvNavTab.FAVORITES -> {
                                FavoritesScreen(
                                    favorites = favorites,
                                    history = history,
                                    onRequestPrefetch = viewModel::requestPosterPrefetch,
                                    onOpenDetails = viewModel::openReleaseDetails
                                )
                            }

                            TvNavTab.SETTINGS -> {
                                SettingsScreen(
                                    settings = settings,
                                    userProfile = userProfile,
                                    favoritesCount = favorites.size,
                                    watchedCount = history.size,
                                    isLoggedIn = uiState.isLoggedIn,
                                    isLoggingIn = uiState.isLoggingIn,
                                    isRefreshingProfile = uiState.isRefreshingProfile,
                                    statusBanner = uiState.settingsStatusBanner,
                                    cacheSizeFormatted = uiState.cacheSizeFormatted,
                                    onRemoteVisible = viewModel::setRemoteVisible,
                                    phoneRemoteStatus = uiState.phoneRemoteStatus,
                                    qrCodeBitmap = uiState.qrCodeBitmap,
                                    onUpdateSettings = viewModel::updateAppSettings,
                                    onLoginRuTracker = viewModel::loginToRuTracker,
                                    onOpenBrowserLogin = {
                                        viewModel.openBrowserVerification(
                                            targetPath = "login.php",
                                            prefillUsername = settings.rutrackerUsername,
                                            autoCloseOnLogin = true
                                        )
                                    },
                                    onOpenBrowserVerify = { viewModel.openBrowserVerification() },
                                    onRefreshProfile = { viewModel.refreshUserProfile(silent = false) },
                                    onLogoutRuTracker = viewModel::logoutRuTracker,
                                    onTestTorrServer = viewModel::testTorrServerConnection,
                                    onClearCache = viewModel::clearTorrentCache,
                                    onReloadCatalog = viewModel::loadCatalogFromRuTracker
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Movie / Series Details Overlay
        val detailItem = uiState.selectedReleaseForDetails
        if (detailItem != null) {
            val isFav = favorites.any { it.topicId == detailItem.topicId }
            val hist = continuing.firstOrNull { it.release.topicId == detailItem.topicId }

            TopicDetailOverlay(
                baseItem = detailItem,
                details = uiState.activeTopicDetails,
                isLoadingDetails = uiState.isLoadingTopicDetails,
                detailsError = uiState.topicDetailsError,
                isFavorite = isFav,
                historyEntry = hist,
                onPlayBuiltIn = { details, fileIdx ->
                    viewModel.startPlaybackFromDetails(details, useBuiltInPlayer = true, preferredFileIndex = fileIdx)
                },
                onPlayExternal = { details, fileIdx ->
                    viewModel.startPlaybackFromDetails(details, useBuiltInPlayer = false, preferredFileIndex = fileIdx)
                },
                onToggleFavorite = { viewModel.settingsRepository.toggleFavorite(it) },
                onClose = { viewModel.closeReleaseDetails() }
            )
        }

        // 3. Torrent Metadata / Episode Selector / Prebuffering Modal Overlay
        val lastWatchedFileIdx = uiState.activePlayingRelease?.let { rel ->
            history.firstOrNull { it.release.topicId == rel.topicId }?.lastFileIndex
        }
        TorrentLoadingAndEpisodesOverlay(
            sessionState = torrentState,
            lastWatchedFileIndex = lastWatchedFileIdx,
            episodeProgress = episodeHistory,
            onSelectFile = { vf -> viewModel.selectEpisodeToPlay(vf) },
            onCancel = { viewModel.exitPlayerAndStopStream() }
        )

        // 4. Visible User-Operated Browser Overlay (for Cloudflare browser check or direct RuTracker login)
        val browserUrl = uiState.browserOverlayUrl
        if (browserUrl != null) {
            BrowserVerifyOverlay(
                initialUrl = browserUrl,
                prefillUsername = uiState.browserPrefillUsername,
                autoCloseOnLoginSuccess = uiState.browserAutoCloseOnLogin,
                onUserDetected = { user -> viewModel.onBrowserLoggedInUserDetected(user) },
                onDoneAndReload = { viewModel.closeBrowserOverlay(reloadAfterClose = true) },
                onCancel = { viewModel.closeBrowserOverlay(reloadAfterClose = false) }
            )
        }
    }
}

@Composable
internal fun TopSpatialNavigationHeader(
    selectedTab: FocusRequester,
    currentTab: TvNavTab,
    isLoggedIn: Boolean,
    username: String,
    userProfile: RuTrackerUserProfile?,
    onSelectTab: (TvNavTab) -> Unit
) {
    val contentTabs = remember {
        listOf(
            TvNavTab.HOME to "Главная",
            TvNavTab.MOVIES to "Фильмы",
            TvNavTab.SERIES to "Сериалы",
            TvNavTab.FORUMS to "Разделы",
            TvNavTab.SEARCH to "Поиск",
            TvNavTab.FAVORITES to "Моё"
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Minimalist Cinema Brand Mark
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(CinemaColors.CrimsonBright, CinemaColors.Crimson)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = "RuCinema",
                color = Color.White,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        // Center Floating Spatial Glass Navigation Capsule (fits 100% inside 960dp with zero clipping!)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(CinemaColors.GlassDock)
                .border(1.dp, CinemaColors.GlassStroke, RoundedCornerShape(50))
                .padding(horizontal = 5.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            contentTabs.forEach { (tab, label) ->
                val icon = when (tab) {
                    TvNavTab.HOME -> Icons.Default.Home
                    TvNavTab.MOVIES -> Icons.Default.Movie
                    TvNavTab.SERIES -> Icons.Default.LiveTv
                    TvNavTab.FORUMS -> Icons.Default.Folder
                    TvNavTab.SEARCH -> Icons.Default.Search
                    TvNavTab.FAVORITES -> Icons.Default.Bookmark
                    TvNavTab.SETTINGS -> Icons.Default.Settings
                }
                GlassDockTab(
                    modifier = if (currentTab == tab) Modifier.focusRequester(selectedTab) else Modifier,
                    title = label,
                    icon = icon,
                    isSelected = currentTab == tab,
                    onClick = { onSelectTab(tab) }
                )
            }
        }

        // Right Account Profile & Settings Pill (always visible across the entire app!)
        ProfileHeaderPill(
            isLoggedIn = isLoggedIn,
            username = username,
            avatarUrl = userProfile?.avatarUrl,
            isSelected = currentTab == TvNavTab.SETTINGS,
            onClick = { onSelectTab(TvNavTab.SETTINGS) }
        )
    }
}

@Composable
private fun ProfileHeaderPill(
    isLoggedIn: Boolean,
    username: String,
    avatarUrl: String?,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "profScale"
    )

    val bg by animateColorAsState(
        targetValue = when {
            isFocused -> CinemaColors.FocusFill
            isSelected -> Color.White.copy(alpha = 0.16f)
            else -> CinemaColors.GlassDock
        },
        label = "profBg"
    )

    val fg by animateColorAsState(
        targetValue = if (isFocused) CinemaColors.FocusInk else Color.White,
        label = "profFg"
    )

    Row(
        modifier = Modifier
            .scale(scale)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) Color.White else CinemaColors.GlassStrokeBright,
                shape = RoundedCornerShape(50)
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isLoggedIn) {
            val cleanName = username.ifBlank { "Профиль" }
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(CinemaColors.Crimson),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = cleanName.first().uppercaseChar().toString(),
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                if (!avatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Spacer(Modifier.width(7.dp))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(CinemaColors.Emerald)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = cleanName,
                color = fg,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                tint = if (isFocused) CinemaColors.FocusInk else CinemaColors.TextSecondary,
                modifier = Modifier.size(14.dp)
            )
        } else {
            Icon(
                imageVector = Icons.Default.AccountCircle,
                contentDescription = null,
                tint = if (isFocused) CinemaColors.FocusInk else CinemaColors.Gold,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Войти • Настройки",
                color = fg,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
