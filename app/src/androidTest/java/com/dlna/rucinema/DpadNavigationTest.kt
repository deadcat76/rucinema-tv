package com.dlna.rucinema

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.torrent.TorrentSessionState
import com.dlna.rucinema.ui.screens.TorrentLoadingAndEpisodesOverlay
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dlna.rucinema.data.model.CinemaCollection
import com.dlna.rucinema.data.model.ContentType
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.player.CinemaPlayerScreen
import com.dlna.rucinema.torrent.LiveStreamStats
import com.dlna.rucinema.ui.TvNavTab
import com.dlna.rucinema.ui.components.LocalDetailsVisible
import com.dlna.rucinema.ui.screens.CinemaShelvesScreen
import com.dlna.rucinema.ui.screens.CollectionShelfState
import com.dlna.rucinema.ui.screens.TopicDetailOverlay
import com.dlna.rucinema.ui.theme.CinemaColors
import com.dlna.rucinema.ui.theme.RuCinemaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class DpadNavigationTest {

    @get:Rule(order = 0)
    val nonTouchModeRule = object : ExternalResource() {
        override fun before() {
            InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        }
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sendKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }

    private fun waitForFocused(matcher: SemanticsMatcher, timeoutMs: Long = 6_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodes(matcher and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 6_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitUntilTextGone(text: String, substring: Boolean = false, timeoutMs: Long = 6_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun fixtureShelves(): List<CollectionShelfState> {
        val moviesCol = CinemaCollection(
            id = "hot_new_movies",
            title = "Новинки кино",
            subtitle = "Тестовая подборка фильмов",
            badge = "НОВИНКИ HD",
            contentType = ContentType.MOVIES,
            forumIds = listOf("313")
        )
        val seriesCol = CinemaCollection(
            id = "foreign_series",
            title = "Зарубежные сериалы",
            subtitle = "Тестовая подборка сериалов",
            badge = "СЕРИАЛЫ HD",
            contentType = ContentType.SERIES,
            forumIds = listOf("1803")
        )
        val movies = listOf(
            ReleaseItem("101", "Альфа [2026, WEB-DL 1080p]", "Альфа", year = "2026", seeders = 250),
            ReleaseItem("102", "Бета [2026, WEB-DL 2160p]", "Бета", year = "2026", seeders = 180),
            ReleaseItem("103", "Гамма [2026, WEB-DL 1080p]", "Гамма", year = "2026", seeders = 140),
            ReleaseItem("104", "Дельта [2026, WEB-DL 1080p]", "Дельта", year = "2026", seeders = 90)
        )
        val series = listOf(
            ReleaseItem("201", "Сериал Один [2026, WEB-DL 1080p]", "Сериал Один", year = "2026", seeders = 310, isSeries = true),
            ReleaseItem("202", "Сериал Два [2026, WEB-DL 1080p]", "Сериал Два", year = "2026", seeders = 210, isSeries = true)
        )
        return listOf(
            CollectionShelfState(moviesCol, movies, isLoading = false),
            CollectionShelfState(seriesCol, series, isLoading = false)
        )
    }

    @Composable
    private fun CatalogTestHarness(
        shelves: List<CollectionShelfState>,
        history: List<WatchHistoryItem> = emptyList(),
        onQuickPlay: (ReleaseItem) -> Unit = {}
    ) {
        var currentTab by remember { mutableStateOf(TvNavTab.HOME) }
        var selectedForDetails by remember { mutableStateOf<ReleaseItem?>(null) }
        val selectedTab = remember { FocusRequester() }
        val catalogFocused = remember { mutableStateOf(false) }
        val tabState = rememberSaveableStateHolder()
        val detailsVisible = selectedForDetails != null

        LaunchedEffect(Unit) {
            selectedTab.requestFocus()
        }

        BackHandler(enabled = catalogFocused.value && !detailsVisible) {
            selectedTab.requestFocus()
        }

        val visibleShelves = when (currentTab) {
            TvNavTab.MOVIES -> shelves.filter { it.collection.contentType == ContentType.MOVIES }
            TvNavTab.SERIES -> shelves.filter { it.collection.contentType == ContentType.SERIES }
            else -> shelves
        }

        RuCinemaTheme {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CinemaColors.Background)
            ) {
                Column(Modifier.fillMaxSize()) {
                    TopSpatialNavigationHeader(
                        selectedTab = selectedTab,
                        currentTab = currentTab,
                        isLoggedIn = false,
                        username = "",
                        userProfile = null,
                        onSelectTab = { currentTab = it }
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .onFocusChanged { catalogFocused.value = it.hasFocus }
                            .focusGroup()
                    ) {
                        CompositionLocalProvider(LocalDetailsVisible provides detailsVisible) {
                            tabState.SaveableStateProvider(currentTab.name) {
                                CinemaShelvesScreen(
                                    shelves = visibleShelves,
                                    history = history,
                                    errorMessage = null,
                                    isGlobalLoading = false,
                                    qualityFilter = null,
                                    onQualityFilterChange = null,
                                    onRequestPrefetch = {},
                                    onOpenDetails = { selectedForDetails = it },
                                    onQuickPlay = onQuickPlay,
                                    onRetry = {},
                                    onOpenBrowserVerify = {},
                                    onOpenSettings = {}
                                )
                            }
                        }
                    }
                }

                val detailItem = selectedForDetails
                if (detailItem != null) {
                    val details = TopicDetails(
                        release = detailItem,
                        posterUrl = null,
                        screenshots = emptyList(),
                        description = "Описание тестового фильма ${detailItem.cleanTitle}",
                        specs = emptyList(),
                        magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                        torrentDownloadUrl = null,
                        infoHash = "0123456789abcdef0123456789abcdef01234567"
                    )
                    TopicDetailOverlay(
                        baseItem = detailItem,
                        details = details,
                        isLoadingDetails = false,
                        detailsError = null,
                        isFavorite = false,
                        historyEntry = null,
                        onPlayBuiltIn = { _, _ -> },
                        onPlayExternal = { _, _ -> },
                        onToggleFavorite = {},
                        onClose = { selectedForDetails = null }
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun setTvContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            var keyboardReady by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                inputModeManager.requestInputMode(InputMode.Keyboard)
                keyboardReady = true
            }
            if (keyboardReady) {
                RuCinemaTheme {
                    content()
                }
            }
        }
    }

    @Test
    fun catalogTabSwitchAndReturnToTabViaDpad() {
        setTvContent {
            CatalogTestHarness(fixtureShelves())
        }

        // Active tab receives initial focus without mouse/touch.
        waitForFocused(hasText("Главная"))
        composeRule.onNodeWithText("Главная").assertIsFocused()

        // Move right to "Фильмы" and activate via D-Pad OK.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithText("Фильмы").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Новинки кино")
        waitUntilTextGone("Зарубежные сериалы")

        // Move right to "Сериалы" and activate via D-Pad OK.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithText("Сериалы").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Зарубежные сериалы")
        waitUntilTextGone("Новинки кино")

        // Move down into the series content, then press Back to return focus to the active tab.
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        sendKey(KeyEvent.KEYCODE_BACK)
        waitForFocused(hasText("Сериалы"))
        composeRule.onNodeWithText("Сериалы").assertIsFocused()
    }

    @Test
    fun catalogOpenDetailsAndReturnFocusToExactPosterViaDpad() {
        setTvContent {
            CatalogTestHarness(fixtureShelves())
        }

        waitForFocused(hasText("Главная"))

        // Navigate down from top tab -> hero action -> first shelf poster, without any touch/click.
        var reachedPoster101 = false
        repeat(6) {
            if (composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "poster_101") and isFocused()
                ).fetchSemanticsNodes().isNotEmpty()
            ) {
                reachedPoster101 = true
                return@repeat
            }
            sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        assertTrue("Expected D-Pad Down to focus first poster card (poster_101)", reachedPoster101)

        // Move right to the second poster card (poster_102) and verify focus.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithTag("poster_102").assertIsFocused()

        // Press OK to open TopicDetailOverlay.
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Описание тестового фильма Бета")
        waitForFocused(hasText("Смотреть сейчас"))

        // Press Back to close TopicDetailOverlay and verify focus returns to the exact same poster (poster_102).
        sendKey(KeyEvent.KEYCODE_BACK)
        waitUntilTextGone("Описание тестового фильма Бета")
        waitForFocused(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "poster_102"))
        composeRule.onNodeWithTag("poster_102").assertIsFocused()
    }

    private fun capturePreview(name: String) {
        if (InstrumentationRegistry.getArguments().getString("previews") != "true") return
        composeRule.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val image = instrumentation.uiAutomation.takeScreenshot()
        File(instrumentation.targetContext.cacheDir, "$name.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
    }

    @Test
    fun pickerOwnsDpadOverFocusedDetailsAndBackRestoresPlay() {
        val show = ReleaseItem("demo", "Тест", "Тест", isSeries = true)
        val details = TopicDetails(
            release = show, posterUrl = null, screenshots = emptyList(),
            description = "Описание", specs = emptyList(), magnetUri = null,
            torrentDownloadUrl = null, infoHash = null
        )
        val files = (1..10).map {
            val name = "S01E$it.mkv"
            TorrentVideoFile(it, name, name, 1000)
        }
        var state by mutableStateOf<TorrentSessionState>(TorrentSessionState.Idle)
        var selected: Int? = null
        var backgroundActions = 0
        setTvContent {
            Box(Modifier.fillMaxSize()) {
                TopicDetailOverlay(
                    baseItem = show, details = details, isLoadingDetails = false,
                    detailsError = null, isFavorite = false, historyEntry = null,
                    onPlayBuiltIn = { _, _ ->
                        backgroundActions++
                        state = TorrentSessionState.ResolvingMetadata(show.cleanTitle, "Test")
                    },
                    onPlayExternal = { _, _ -> backgroundActions++ },
                    onToggleFavorite = { backgroundActions++ }, onClose = { backgroundActions++ }
                )
                TorrentLoadingAndEpisodesOverlay(state, null, emptyMap(),
                    { selected = it.index }, { state = TorrentSessionState.Idle })
            }
        }
        waitForFocused(hasText("Выбрать серию"))
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForFocused(hasText("Отмена"))
        composeRule.runOnIdle { state = TorrentSessionState.AwaitingFileSelection(show.cleanTitle, files) }
        waitForFocused(hasTestTag("episode_1"))
        sendKey(KeyEvent.KEYCODE_DPAD_UP)
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        waitForFocused(hasTestTag("episode_2"))
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(selected == 2)
        sendKey(KeyEvent.KEYCODE_BACK)
        waitUntilTextGone("Просмотрено  0 / 10")
        waitForFocused(hasText("Выбрать серию"))
        assertTrue(backgroundActions == 1)
    }

    @Test
    fun seasonNavigationRestoresDeepEpisodeAndSwitchesByFileIndex() {
        val show = ReleaseItem("demo", "Полярный круг", "Полярный круг", isSeries = true)
        val files = (1..3).flatMap { season ->
            (1..80).map { number ->
                val name = "Polar.Circle.S%02dE%02d.1080p.mkv".format(season, number)
                TorrentVideoFile(season * 100 + number, name, name, 1_850_000_000)
            }
        }
        val progress = (201..242).associateWith {
            WatchHistoryItem(show, it, positionMs = if (it == 242) 1040000 else 2700000, durationMs = 2700000)
        }
        var chosen: Int? = null
        setTvContent {
            TorrentLoadingAndEpisodesOverlay(
                TorrentSessionState.AwaitingFileSelection(show.cleanTitle, files),
                242, progress, { chosen = it.index }, {}
            )
        }
        waitForFocused(hasTestTag("episode_242"))
        waitForText("17:20 из 45:00")
        waitForText("Просмотрено  41 / 80")
        sendKey(KeyEvent.KEYCODE_DPAD_UP)
        waitForFocused(hasTestTag("episode_241"))
        capturePreview("episodes")
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        waitForFocused(hasTestTag("episode_301"))
        repeat(8) { sendKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        waitForFocused(hasTestTag("episode_309"))
        sendKey(KeyEvent.KEYCODE_DPAD_LEFT)
        waitForFocused(hasTestTag("episode_241"))
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        waitForFocused(hasTestTag("episode_309"))
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(chosen == 309)
    }

    @Test
    fun continueShelfStartsSelectedTitleEvenWhenCatalogIsOffline() {
        val titles = listOf("Полярный круг", "По ту сторону", "Пятый причал", "Тихая долина", "Линия ветра")
        val entries = (1..5).map {
            val show = ReleaseItem("s$it", titles[it - 1], titles[it - 1], isSeries = true)
            WatchHistoryItem(show, it, "Сезон 1 • Серия 0$it", 420000L * it, 2700000)
        }
        var chosen: String? = null
        setTvContent { CatalogTestHarness(emptyList(), entries) { chosen = it.topicId } }
        waitForFocused(hasText("Главная"))
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        // Spatial focus enters the row below the active tab. Move to its leading edge.
        repeat(5) { sendKey(KeyEvent.KEYCODE_DPAD_LEFT) }
        waitForFocused(hasTestTag("poster_s1"))
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        waitForFocused(hasTestTag("poster_s2"))
        capturePreview("continue")
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(chosen == "s2")
    }

    @Test
    fun pauseDuringBufferingSurvivesFirstData() = withDelayedClip { gate ->
        waitForText("Буферизация", substring = true)
        waitForFocused(hasText("Пауза"))
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Играть")
        gate.countDown()
        waitForText("00:12", substring = true)
        composeRule.onNodeWithText("Играть").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.waitUntil(5000L) { hasTimestampAtLeastSeconds(1) }
    }

    @Test
    fun playerReconnectsAfterTemporaryHttpError() = withDelayedClip(failFirst = true) { gate ->
        waitForText("Переподключение", substring = true, timeoutMs = 25_000L)
        gate.countDown()
        composeRule.waitUntil(10_000L) { hasTimestampAtLeastSeconds(1) }
    }

    private fun withDelayedClip(failFirst: Boolean = false, verify: (CountDownLatch) -> Unit) {
        val wav = createSilentWavFile(durationSeconds = 12)
        val gate = CountDownLatch(1)
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                if (failFirst && gate.count > 0) {
                    return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not ready")
                }
                gate.await(15, TimeUnit.SECONDS)
                return newFixedLengthResponse(Response.Status.OK, "audio/wav", wav.inputStream(), wav.length())
            }
        }
        try {
            server.start()
            val clip = TorrentVideoFile(0, "test.wav", "test.wav", wav.length(), "Test")
            setTvContent {
                CinemaPlayerScreen(
                    movieTitle = "Тест", streamUrl = "http://127.0.0.1:${server.listeningPort}/test.wav",
                    activeFile = clip, allFiles = listOf(clip), liveStats = LiveStreamStats(),
                    initialPositionMs = 0L, onSwitchEpisode = {}, onOpenInExternalPlayer = {},
                    onSaveProgress = { _, _ -> }, onExitPlayer = {}
                )
            }
            verify(gate)
        } finally {
            gate.countDown()
            server.stop()
            wav.delete()
        }
    }

    @Test
    fun playerPauseSeekSideMenuAndExitViaDpad() {
        val wavFile = createSilentWavFile(durationSeconds = 120)
        val episodes = listOf(
            TorrentVideoFile(0, "Test.S01E01.wav", "Test.S01E01.wav", wavFile.length(), "Сезон 1 • Серия 01"),
            TorrentVideoFile(1, "Test.S01E02.wav", "Test.S01E02.wav", wavFile.length(), "Сезон 1 • Серия 02")
        )
        var exitCalled = false
        var savedProgress = false

        try {
            setTvContent {
                CinemaPlayerScreen(
                        movieTitle = "Тестовый сериал",
                        streamUrl = Uri.fromFile(wavFile).toString(),
                        activeFile = episodes.first(),
                        allFiles = episodes,
                        liveStats = LiveStreamStats(engineName = "Тест"),
                        initialPositionMs = 0L,
                        onSwitchEpisode = {},
                        onOpenInExternalPlayer = {},
                        onSaveProgress = { _, _ -> savedProgress = true },
                        onExitPlayer = { exitCalled = true }
                    )
            }

            // Wait for ExoPlayer to finish buffering the 2-minute test clip and focus the Pause button on OSD.
            waitUntilTextGone("Буферизация", substring = true, timeoutMs = 10_000L)
            waitForText("02:00", substring = true, timeoutMs = 10_000L)
            waitForText("Пауза", timeoutMs = 10_000L)
            waitForFocused(hasText("Пауза"), timeoutMs = 10_000L)

            // 1. Pause and resume via D-Pad OK while OSD is visible.
            sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            waitForText("Играть")
            composeRule.onNodeWithText("Играть").assertIsFocused()

            sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            waitForText("Пауза")
            composeRule.onNodeWithText("Пауза").assertIsFocused()

            // 2. Seek via timeline scrubber (D-Pad Up -> Right +30s -> Left -30s -> Down back to Play/Pause).
            sendKey(KeyEvent.KEYCODE_DPAD_UP)
            waitForText("◀ -30с / +30с ▶", substring = true)

            sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.waitUntil(5_000L) { hasTimestampAtLeastSeconds(55) }
            // Let the preview settle and verify the actual playback clock too.
            composeRule.waitUntil(5_000L) { hasTimestampAtLeastSeconds(62) }
            sendKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.waitUntil(5_000L) {
                hasTimestampAtLeastSeconds(25)
            }

            sendKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.waitUntil(5_000L) {
                hasTimestampAtMostSeconds(15)
            }

            sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
            waitForFocused(hasText("Пауза"))

            // 3. Seek via "+15с" button (Right -> -15с, Right -> +15с, OK -> +15s).
            sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithText("-15с").assertIsFocused()
            sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithText("+15с").assertIsFocused()
            sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            composeRule.waitUntil(5_000L) {
                hasTimestampAtLeastSeconds(12)
            }

            // 4. Open side menu ("Субтитры") via D-Pad, verify focus inside drawer, exit via Back and restore focus.
            var reachedSubtitles = false
            repeat(6) {
                if (composeRule.onAllNodes(hasText("Субтитры") and isFocused()).fetchSemanticsNodes().isNotEmpty()) {
                    reachedSubtitles = true
                    return@repeat
                }
                sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            }
            assertTrue("Expected D-Pad Right to focus Субтитры button", reachedSubtitles)

            sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            waitForText("Отключить субтитры")
            waitForFocused(hasText("Отключить субтитры"))

            sendKey(KeyEvent.KEYCODE_BACK)
            waitUntilTextGone("Отключить субтитры")
            assertTrue("Back from side sheet must not exit player", !exitCalled)
            waitForFocused(hasText("Субтитры"))

            sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            waitForFocused(hasText("Серии (2)"))
            sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            waitForFocused(hasTestTag("episode_0"))
            sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
            waitForFocused(hasTestTag("episode_1"))
            sendKey(KeyEvent.KEYCODE_BACK)
            waitForFocused(hasText("Серии (2)"))

            // Both trailing buttons must fit even when "След. серия" is present.
            for (label in listOf("Vimu/VLC", "Выход")) {
                composeRule.onNodeWithText(label).assertIsDisplayed().assertWidthIsAtLeast(80.dp)
            }
            repeat(2) { sendKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
            waitForFocused(hasText("Vimu/VLC"))
            sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            waitForFocused(hasText("Выход"))
            capturePreview("player-controls")
            sendKey(KeyEvent.KEYCODE_DPAD_LEFT)
            waitForFocused(hasText("Vimu/VLC"))

            // 5. Back hides OSD without exiting; D-Pad OK while OSD hidden toggles pause and shows OSD.
            sendKey(KeyEvent.KEYCODE_BACK)
            waitUntilTextGone("Субтитры")
            assertTrue("First Back must only hide OSD", !exitCalled)

            sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            waitForText("Играть")

            // 6. Back hides OSD, second Back exits player cleanly and saves progress.
            sendKey(KeyEvent.KEYCODE_BACK)
            waitUntilTextGone("Играть")
            sendKey(KeyEvent.KEYCODE_BACK)
            composeRule.waitUntil(5_000L) { exitCalled }
            assertTrue("Player should save playback progress on exit", savedProgress)
        } finally {
            wavFile.delete()
        }
    }

    private fun currentPlayerPositionSeconds(): Int? {
        val nodes = composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "player_position"),
            useUnmergedTree = true
        ).fetchSemanticsNodes()
        val text = nodes.firstOrNull()
            ?.config
            ?.getOrElse(SemanticsProperties.Text) { emptyList() }
            ?.firstOrNull()
            ?.text
            ?: return null
        return parseMmSsSeconds(text)
    }

    private fun hasTimestampAtLeastSeconds(minSeconds: Int): Boolean {
        val sec = currentPlayerPositionSeconds() ?: return false
        return sec >= minSeconds
    }

    private fun hasTimestampAtMostSeconds(maxSeconds: Int): Boolean {
        val sec = currentPlayerPositionSeconds() ?: return false
        return sec <= maxSeconds
    }

    private fun parseMmSsSeconds(text: String): Int? {
        val parts = text.split(':')
        if (parts.size != 2) return null
        val mins = parts[0].toIntOrNull() ?: return null
        val secs = parts[1].toIntOrNull() ?: return null
        return mins * 60 + secs
    }

    private fun createSilentWavFile(durationSeconds: Int): File {
        val sampleRate = 8000
        val dataSize = sampleRate * durationSeconds
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "dpad_test_silent.wav")
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // Mono
            putInt(sampleRate)
            putInt(sampleRate) // Byte rate (8-bit mono)
            putShort(1) // Block align
            putShort(8) // Bits per sample
            put("data".toByteArray())
            putInt(dataSize)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            // 8-bit unsigned PCM silence is 0x80
            val chunk = ByteArray(8000) { 0x80.toByte() }
            repeat(durationSeconds) { out.write(chunk) }
        }
        return file
    }
}
