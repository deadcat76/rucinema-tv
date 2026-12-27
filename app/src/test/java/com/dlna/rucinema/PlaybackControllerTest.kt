package com.dlna.rucinema

import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.PlayerPreference
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.torrent.LiveStreamStats
import com.dlna.rucinema.torrent.TorrentSessionState
import com.dlna.rucinema.ui.ExternalPlayerRequest
import com.dlna.rucinema.ui.PlaybackController
import com.dlna.rucinema.ui.PlaybackUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerTest {

    private val seriesRelease = ReleaseItem(
        topicId = "6500001",
        rawTitle = "Сёгун / Shogun [2024, WEB-DL 1080p]",
        cleanTitle = "Сёгун",
        isSeries = true
    )

    private val topicDetails = TopicDetails(
        release = seriesRelease,
        posterUrl = "https://example.com/poster.jpg",
        screenshots = emptyList(),
        description = "Описание",
        specs = emptyList(),
        magnetUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
        torrentDownloadUrl = "https://rutracker.org/forum/dl.php?t=6500001",
        infoHash = "0123456789abcdef0123456789abcdef01234567"
    )

    private val episode1 = TorrentVideoFile(0, "Shogun.S01E01.mkv", "Shogun.S01E01.mkv", 2_000_000_000L, "Сезон 1 • Серия 01")
    private val episode2 = TorrentVideoFile(1, "Shogun.S01E02.mkv", "Shogun.S01E02.mkv", 2_100_000_000L, "Сезон 1 • Серия 02")

    private data class RecordedProgress(
        val topicId: String,
        val fileIndex: Int,
        val fileName: String,
        val positionMs: Long,
        val durationMs: Long
    )

    private class Harness(
        initialSettings: AppSettings = AppSettings(),
        initialHistory: List<WatchHistoryItem> = emptyList(),
        var detailsLoader: suspend (String, ReleaseItem) -> TopicDetails = { _, _ -> error("Not configured") }
    ) {
        val sessionState = MutableStateFlow<TorrentSessionState>(TorrentSessionState.Idle)
        val settings = MutableStateFlow(initialSettings)
        val history = MutableStateFlow(initialHistory)
        val playbackState = MutableStateFlow(PlaybackUiState())

        val startedStreams = mutableListOf<Pair<String?, Int?>>()
        val selectedEpisodes = mutableListOf<TorrentVideoFile>()
        val recordedProgress = mutableListOf<RecordedProgress>()
        val fallbackDetailsOpened = mutableListOf<ReleaseItem>()
        var stopCount = 0
        var cacheDirtyCount = 0

        val controller = PlaybackController(
            sessionState = sessionState,
            settings = settings,
            history = history,
            readPlaybackState = { playbackState.value },
            updatePlaybackState = { transform -> playbackState.value = transform(playbackState.value) },
            startStream = { topicId, _, _, _, _, _, preferredFileIndex ->
                startedStreams.add(topicId to preferredFileIndex)
            },
            selectEpisodeOrFile = { selectedEpisodes.add(it) },
            stopStream = { stopCount++ },
            recordWatchProgress = { rel, fileIndex, fileName, posMs, durMs, _ ->
                recordedProgress.add(RecordedProgress(rel.topicId, fileIndex, fileName, posMs, durMs))
            },
            loadTopicDetails = { id, fallback -> detailsLoader(id, fallback) },
            onFallbackOpenDetails = { fallbackDetailsOpened.add(it) },
            onCacheSizeDirty = { cacheDirtyCount++ }
        )
    }

    @Test
    fun builtInReadyOpensFullscreenOnceWithoutEmittingExternalEvent() = runTest {
        val harness = Harness()
        val externalEvents = mutableListOf<ExternalPlayerRequest>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            harness.controller.externalPlayerEvents.collect { externalEvents.add(it) }
        }
        val observeJob = harness.controller.observeSession(this)

        harness.controller.startPlaybackFromDetails(topicDetails, useBuiltInPlayer = true, preferredFileIndex = 0)
        assertFalse(harness.playbackState.value.isPlayerFullscreenOpen)

        val ready1 = TorrentSessionState.Ready(
            title = "Сёгун",
            file = episode1,
            allFiles = listOf(episode1, episode2),
            streamUrl = "http://127.0.0.1:8081/stream/a/ep1.mkv",
            stats = LiveStreamStats(peers = 5)
        )
        harness.sessionState.value = ready1
        harness.sessionState.value = ready1.copy(stats = LiveStreamStats(peers = 12))
        testScheduler.advanceUntilIdle()

        assertTrue(harness.playbackState.value.isPlayerFullscreenOpen)
        assertTrue(externalEvents.isEmpty())

        observeJob.cancel()
        collectJob.cancel()
    }

    @Test
    fun externalReadyRestoresExactEpisodeHistoryAndPreventsDoubleLaunch() = runTest {
        val harness = Harness(
            initialHistory = listOf(
                WatchHistoryItem(seriesRelease, lastFileIndex = 0, positionMs = 45_000L, durationMs = 3_600_000L),
                WatchHistoryItem(seriesRelease, lastFileIndex = 1, positionMs = 128_000L, durationMs = 3_600_000L)
            )
        )
        val externalEvents = mutableListOf<ExternalPlayerRequest>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            harness.controller.externalPlayerEvents.collect { externalEvents.add(it) }
        }
        val observeJob = harness.controller.observeSession(this)

        harness.controller.startPlaybackFromDetails(topicDetails, useBuiltInPlayer = false, preferredFileIndex = 1)
        val readyEp2 = TorrentSessionState.Ready(
            title = "Сёгун",
            file = episode2,
            allFiles = listOf(episode1, episode2),
            streamUrl = "http://127.0.0.1:8081/stream/b/ep2.mkv",
            stats = LiveStreamStats(peers = 4)
        )
        // Simulate periodic stats updates for the same active stream URL.
        harness.sessionState.value = readyEp2
        harness.sessionState.value = readyEp2.copy(stats = LiveStreamStats(peers = 9))
        harness.sessionState.value = readyEp2.copy(stats = LiveStreamStats(peers = 15))
        testScheduler.advanceUntilIdle()

        assertEquals(1, externalEvents.size)
        assertEquals(128_000L, externalEvents.single().resumePositionMs)
        assertEquals(episode2.name, externalEvents.single().fileName)
        assertFalse(harness.playbackState.value.isPlayerFullscreenOpen)

        observeJob.cancel()
        collectJob.cancel()
    }

    @Test
    fun handoffFromBuiltInToExternalPlayerNeverLaunchesTwice() = runTest {
        val harness = Harness()
        val externalEvents = mutableListOf<ExternalPlayerRequest>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            harness.controller.externalPlayerEvents.collect { externalEvents.add(it) }
        }
        val observeJob = harness.controller.observeSession(this)

        harness.controller.startPlaybackFromDetails(topicDetails, useBuiltInPlayer = true, preferredFileIndex = 0)
        val ready = TorrentSessionState.Ready(
            title = "Сёгун",
            file = episode1,
            allFiles = listOf(episode1, episode2),
            streamUrl = "http://127.0.0.1:8081/stream/c/ep1.mkv",
            stats = LiveStreamStats(peers = 8)
        )
        harness.sessionState.value = ready
        testScheduler.advanceUntilIdle()
        assertTrue(harness.playbackState.value.isPlayerFullscreenOpen)

        // Handoff from built-in player to external player at current position.
        harness.controller.openCurrentStreamInExternalPlayer(currentPositionMs = 77_000L)
        // Subsequent Ready ticks and duplicate handoff taps must not emit another launch.
        harness.sessionState.value = ready.copy(stats = LiveStreamStats(peers = 14))
        harness.controller.openCurrentStreamInExternalPlayer(currentPositionMs = 78_000L)
        testScheduler.advanceUntilIdle()

        assertFalse(harness.playbackState.value.isPlayerFullscreenOpen)
        assertFalse(harness.playbackState.value.openInBuiltInPlayerWhenReady)
        assertEquals(1, externalEvents.size)
        assertEquals(77_000L, externalEvents.single().resumePositionMs)

        observeJob.cancel()
        collectJob.cancel()
    }

    @Test
    fun selectEpisodeToPlayResetsLaunchGateForNextExternalLaunch() = runTest {
        val harness = Harness(
            initialHistory = listOf(
                WatchHistoryItem(seriesRelease, lastFileIndex = 1, positionMs = 90_000L, durationMs = 3_600_000L)
            )
        )
        val externalEvents = mutableListOf<ExternalPlayerRequest>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            harness.controller.externalPlayerEvents.collect { externalEvents.add(it) }
        }
        val observeJob = harness.controller.observeSession(this)

        harness.controller.startPlaybackFromDetails(topicDetails, useBuiltInPlayer = false, preferredFileIndex = 0)
        harness.sessionState.value = TorrentSessionState.Ready(
            title = "Сёгун",
            file = episode1,
            allFiles = listOf(episode1, episode2),
            streamUrl = "http://127.0.0.1:8081/stream/ep1",
            stats = LiveStreamStats()
        )
        testScheduler.advanceUntilIdle()
        assertEquals(1, externalEvents.size)

        harness.controller.selectEpisodeToPlay(episode2)
        harness.sessionState.value = TorrentSessionState.Ready(
            title = "Сёгун",
            file = episode2,
            allFiles = listOf(episode1, episode2),
            streamUrl = "http://127.0.0.1:8081/stream/ep2",
            stats = LiveStreamStats()
        )
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(episode2), harness.selectedEpisodes)
        assertEquals(2, externalEvents.size)
        assertEquals(90_000L, externalEvents.last().resumePositionMs)

        observeJob.cancel()
        collectJob.cancel()
    }

    @Test
    fun savePlaybackProgressRespectsGuardAndRecordsEpisodeLabel() {
        val harness = Harness()
        harness.controller.startPlaybackFromDetails(topicDetails, useBuiltInPlayer = true, preferredFileIndex = 0)

        // Too short with unknown duration -> ignored
        harness.controller.savePlaybackProgress(episode1, positionMs = 5_000L, durationMs = 0L)
        assertTrue(harness.recordedProgress.isEmpty())

        // Known duration or > 10s position -> recorded with episodeLabel
        harness.controller.savePlaybackProgress(episode1, positionMs = 12_000L, durationMs = 0L)
        harness.controller.savePlaybackProgress(episode2.copy(episodeLabel = null), positionMs = 60_000L, durationMs = 3_000_000L)

        assertEquals(2, harness.recordedProgress.size)
        assertEquals("Сезон 1 • Серия 01", harness.recordedProgress[0].fileName)
        assertEquals(episode2.name, harness.recordedProgress[1].fileName)
        assertEquals(1, harness.recordedProgress[1].fileIndex)
    }

    @Test
    fun quickPlayFromHeroStartsPlaybackOnSuccessAndFallsBackToDetailsOnFailure() = runTest {
        val okHarness = Harness(
            initialSettings = AppSettings(playerPreference = PlayerPreference.EXTERNAL),
            detailsLoader = { _, _ -> topicDetails }
        )
        okHarness.controller.quickPlayFromHero(this, seriesRelease)
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("6500001" to null), okHarness.startedStreams)
        assertFalse(okHarness.playbackState.value.openInBuiltInPlayerWhenReady)
        assertTrue(okHarness.fallbackDetailsOpened.isEmpty())

        val failHarness = Harness(detailsLoader = { _, _ -> throw IllegalStateException("offline") })
        failHarness.controller.quickPlayFromHero(this, seriesRelease)
        testScheduler.advanceUntilIdle()

        assertTrue(failHarness.startedStreams.isEmpty())
        assertEquals(listOf(seriesRelease), failHarness.fallbackDetailsOpened)
    }

    @Test
    fun exitPlayerAndDirectMagnetUpdateStateStopStreamAndRefreshCache() {
        val harness = Harness(initialSettings = AppSettings(playerPreference = PlayerPreference.BUILT_IN))
        harness.controller.playDirectMagnet(title = "Test Movie", magnetUri = "magnet:?xt=urn:btih:abc", nowMs = 12345L)

        assertEquals("magnet_12345", harness.playbackState.value.activePlayingRelease?.topicId)
        assertTrue(harness.playbackState.value.openInBuiltInPlayerWhenReady)
        assertEquals(listOf(null to null), harness.startedStreams)

        harness.playbackState.value = harness.playbackState.value.copy(isPlayerFullscreenOpen = true)
        harness.controller.exitPlayerAndStopStream()

        assertFalse(harness.playbackState.value.isPlayerFullscreenOpen)
        assertEquals(1, harness.stopCount)
        assertEquals(1, harness.cacheDirtyCount)
    }

    @Test
    fun latestQuickPlayWins() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val h = Harness { id, item ->
            if (id == "A") gate.await()
            topicDetails.copy(release = item)
        }
        h.controller.quickPlayFromHero(this, seriesRelease.copy(topicId = "A"))
        testScheduler.runCurrent()
        h.controller.quickPlayFromHero(this, seriesRelease.copy(topicId = "B"))
        testScheduler.runCurrent()
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("B"), h.startedStreams.map { it.first })
    }
    @Test
    fun exitOrDirectPlayCancelsPendingHeroWithoutOpeningFallback() = runTest {
        for (direct in listOf(false, true)) {
            val h = Harness { _, _ -> kotlinx.coroutines.awaitCancellation() }
            val pending = h.controller.quickPlayFromHero(this, seriesRelease)
            testScheduler.runCurrent()
            if (direct) h.controller.playDirectMagnet("B", "magnet:?xt=test")
            else h.controller.exitPlayerAndStopStream()
            testScheduler.runCurrent()
            assertTrue(pending.isCancelled)
            assertTrue(h.fallbackDetailsOpened.isEmpty())
            assertEquals(if (direct) 1 else 0, h.startedStreams.size)
        }
    }

    @Test
    fun quickPlayTargetsExactSavedEpisode() = runTest {
        val saved = WatchHistoryItem(seriesRelease, 42, positionMs = 45000, durationMs = 120000)
        val harness = Harness(initialHistory = listOf(saved)) { _, _ -> topicDetails }
        harness.controller.quickPlayFromHero(this, seriesRelease)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(seriesRelease.topicId to 42), harness.startedStreams)
    }
}
