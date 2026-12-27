package com.dlna.rucinema.ui

import com.dlna.rucinema.data.continueWatching
import com.dlna.rucinema.data.resumePosition
import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.PlayerPreference
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.torrent.TorrentSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

internal data class PlaybackUiState(
    val activePlayingRelease: ReleaseItem? = null,
    val openInBuiltInPlayerWhenReady: Boolean = true,
    val isPlayerFullscreenOpen: Boolean = false
)

/**
 * Coordinates playback startup, built-in vs external player handoff, single-launch gating,
 * and per-episode watch history persistence independently of AndroidViewModel.
 */
internal class PlaybackController(
    private val sessionState: StateFlow<TorrentSessionState>,
    private val settings: StateFlow<AppSettings>,
    private val history: StateFlow<List<WatchHistoryItem>>,
    private val readPlaybackState: () -> PlaybackUiState,
    private val updatePlaybackState: ((PlaybackUiState) -> PlaybackUiState) -> Unit,
    private val startStream: (
        topicId: String?,
        title: String,
        magnetUri: String?,
        torrentDownloadUrl: String?,
        posterUrl: String?,
        refererUrl: String?,
        preferredFileIndex: Int?
    ) -> Unit,
    private val selectEpisodeOrFile: (TorrentVideoFile) -> Unit,
    private val stopStream: () -> Unit,
    private val recordWatchProgress: (
        release: ReleaseItem,
        fileIndex: Int,
        fileName: String,
        positionMs: Long,
        durationMs: Long,
        next: TorrentVideoFile?
    ) -> Unit,
    private val loadTopicDetails: suspend (topicId: String, fallback: ReleaseItem) -> TopicDetails,
    private val onFallbackOpenDetails: (ReleaseItem) -> Unit,
    private val onCacheSizeDirty: () -> Unit,
    private val externalLaunch: ExternalLaunchGate = ExternalLaunchGate()
) {
    private val _externalPlayerEvents = MutableSharedFlow<ExternalPlayerRequest>(extraBufferCapacity = 1)
    val externalPlayerEvents: SharedFlow<ExternalPlayerRequest> = _externalPlayerEvents.asSharedFlow()

    fun observeSession(scope: CoroutineScope): Job = scope.launch {
        sessionState.collect { session ->
            if (session is TorrentSessionState.Ready) {
                val state = readPlaybackState()
                if (state.openInBuiltInPlayerWhenReady) {
                    if (!state.isPlayerFullscreenOpen) {
                        updatePlaybackState { it.copy(isPlayerFullscreenOpen = true) }
                    }
                } else if (externalLaunch.claim(session.streamUrl)) {
                    val resumeMs = state.activePlayingRelease?.let { rel ->
                        history.value
                            .firstOrNull { it.release.topicId == rel.topicId && it.lastFileIndex == session.file.index }
                            ?.resumePosition() ?: 0L
                    } ?: 0L

                    _externalPlayerEvents.tryEmit(
                        ExternalPlayerRequest(
                            streamUrl = session.streamUrl,
                            title = session.title,
                            fileName = session.file.name,
                            resumePositionMs = resumeMs
                        )
                    )
                }
            }
        }
    }

    private var quickPlayJob: Job? = null

    private fun cancelQuickPlay() {
        quickPlayJob?.cancel()
        quickPlayJob = null
    }

    fun quickPlayFromHero(scope: CoroutineScope, item: ReleaseItem): Job {
        cancelQuickPlay()
        val useBuiltIn = settings.value.playerPreference == PlayerPreference.BUILT_IN
        return scope.launch {
            val details = runCatching { loadTopicDetails(item.topicId, item) }.getOrNull()
            if (!isActive) return@launch
            quickPlayJob = null
            if (details != null) {
                val target = history.value.continueWatching().firstOrNull { it.release.topicId == item.topicId }
                startPlaybackFromDetails(details, useBuiltInPlayer = useBuiltIn, preferredFileIndex = target?.lastFileIndex)
            } else {
                onFallbackOpenDetails(item)
            }
        }.also { quickPlayJob = it }
    }

    fun startPlaybackFromDetails(
        details: TopicDetails,
        useBuiltInPlayer: Boolean,
        preferredFileIndex: Int?
    ) {
        cancelQuickPlay()
        externalLaunch.reset()
        updatePlaybackState {
            it.copy(
                activePlayingRelease = details.release,
                openInBuiltInPlayerWhenReady = useBuiltInPlayer,
                isPlayerFullscreenOpen = false
            )
        }
        val referer = "${settings.value.forumBaseUrl}/viewtopic.php?t=${details.release.topicId}"
        startStream(
            details.release.topicId,
            details.release.cleanTitle,
            details.magnetUri,
            details.torrentDownloadUrl,
            details.posterUrl,
            referer,
            preferredFileIndex
        )
    }

    fun playDirectMagnet(title: String, magnetUri: String, nowMs: Long = System.currentTimeMillis()) {
        cancelQuickPlay()
        val directRelease = ReleaseItem(
            topicId = "magnet_$nowMs",
            rawTitle = title,
            cleanTitle = title,
            magnetUri = magnetUri
        )
        externalLaunch.reset()
        updatePlaybackState {
            it.copy(
                activePlayingRelease = directRelease,
                openInBuiltInPlayerWhenReady = settings.value.playerPreference == PlayerPreference.BUILT_IN
            )
        }
        startStream(
            null,
            title,
            magnetUri,
            null,
            null,
            null,
            null
        )
    }

    fun selectEpisodeToPlay(file: TorrentVideoFile) {
        cancelQuickPlay()
        externalLaunch.reset()
        selectEpisodeOrFile(file)
    }

    fun openCurrentStreamInExternalPlayer(currentPositionMs: Long) {
        val session = sessionState.value
        if (session is TorrentSessionState.Ready && externalLaunch.claim(session.streamUrl)) {
            updatePlaybackState { it.copy(isPlayerFullscreenOpen = false, openInBuiltInPlayerWhenReady = false) }
            _externalPlayerEvents.tryEmit(
                ExternalPlayerRequest(
                    streamUrl = session.streamUrl,
                    title = session.title,
                    fileName = session.file.name,
                    resumePositionMs = currentPositionMs
                )
            )
        }
    }

    fun savePlaybackProgress(file: TorrentVideoFile, positionMs: Long, durationMs: Long, next: TorrentVideoFile? = null) {
        if (positionMs <= 10_000L) return
        val release = readPlaybackState().activePlayingRelease ?: return
        recordWatchProgress(
            release,
            file.index,
            file.episodeLabel ?: file.name,
            positionMs,
            durationMs,
            next?.takeIf { release.isSeries || (file.episodeLabel != null && it.episodeLabel != null) }
        )
    }

    fun exitPlayerAndStopStream() {
        cancelQuickPlay()
        updatePlaybackState { it.copy(isPlayerFullscreenOpen = false) }
        stopStream()
        onCacheSizeDirty()
    }
}
