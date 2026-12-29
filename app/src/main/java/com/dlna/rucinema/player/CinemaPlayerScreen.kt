package com.dlna.rucinema.player

import android.app.Activity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.torrent.LiveStreamStats
import com.dlna.rucinema.ui.components.BentoCard
import com.dlna.rucinema.ui.components.CinemaBadge
import com.dlna.rucinema.ui.components.TvActionButton
import com.dlna.rucinema.ui.theme.CinemaColors
import kotlinx.coroutines.delay
import java.util.Locale

private data class SelectableTrack(
    val group: TrackGroup,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean
)

private enum class PlayerSideSheet {
    NONE, AUDIO, SUBTITLES, EPISODES
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CinemaPlayerScreen(
    movieTitle: String,
    streamUrl: String,
    activeFile: TorrentVideoFile,
    allFiles: List<TorrentVideoFile>,
    liveStats: LiveStreamStats,
    initialPositionMs: Long,
    onSwitchEpisode: (TorrentVideoFile) -> Unit,
    onOpenInExternalPlayer: (Long) -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onExitPlayer: () -> Unit,
    cancelPendingRead: (String) -> Unit = {},
    episodeHistory: Map<Int, com.dlna.rucinema.data.model.WatchHistoryItem> = emptyMap()
) {
    val context = LocalContext.current
    val rootFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val sheetButtons = remember { PlayerSideSheet.values().associateWith { FocusRequester() } }
    var returnFocus by remember { mutableStateOf(playPauseFocusRequester) }
    val timelineFocusRequester = remember { FocusRequester() }
    val sideSheetFocusRequester = remember { FocusRequester() }
    val errorFocusRequester = remember { FocusRequester() }

    var showOsd by remember { mutableStateOf(true) }
    var osdInteractionTick by remember { mutableIntStateOf(0) }
    var activeSheet by remember { mutableStateOf(PlayerSideSheet.NONE) }

    var wantsPlayback by remember { mutableStateOf(true) }
    var retries by remember { mutableIntStateOf(0) }
    var retryPending by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var pendingSeek by remember(streamUrl) { mutableLongStateOf(-1L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }

    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var audioTracks by remember { mutableStateOf<List<SelectableTrack>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<SelectableTrack>>(emptyList()) }
    var subtitlesDisabled by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val exoPlayer = remember(context) {
        // Use hardware MediaCodec decoders first (Mi Box S Amlogic H.264/HEVC 4K HDR)
        // with automatic fallback to Jellyfin FFmpeg software decoders (AC3, E-AC3, DTS, TrueHD, FLAC, Opus)
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 50_000, 2_000, 7_000)
            .build()

        ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .build()
    }

    fun refreshTrackLists(tracks: Tracks) {
        val audios = mutableListOf<SelectableTrack>()
        val subs = mutableListOf<SelectableTrack>()

        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    val lang = fmt.language?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.forLanguageTag("ru")) }
                        ?.replaceFirstChar { it.uppercase() }
                    val channels = when (fmt.channelCount) {
                        6 -> "5.1"
                        8 -> "7.1"
                        2 -> "2.0"
                        1 -> "Mono"
                        else -> if (fmt.channelCount > 0) "${fmt.channelCount}ch" else null
                    }
                    val codec = fmt.sampleMimeType?.substringAfter('/')?.uppercase()
                    val title = listOfNotNull(fmt.label, lang, codec, channels)
                        .distinct()
                        .joinToString(" • ")
                        .ifBlank { "Аудиодорожка #${audios.size + 1}" }

                    audios.add(
                        SelectableTrack(
                            group = group.mediaTrackGroup,
                            trackIndex = i,
                            label = title,
                            isSelected = group.isTrackSelected(i)
                        )
                    )
                }
            } else if (group.type == C.TRACK_TYPE_TEXT) {
                for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    val lang = fmt.language?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.forLanguageTag("ru")) }
                        ?.replaceFirstChar { it.uppercase() }
                    val title = listOfNotNull(fmt.label, lang)
                        .distinct()
                        .joinToString(" • ")
                        .ifBlank { "Субтитры #${subs.size + 1}" }

                    subs.add(
                        SelectableTrack(
                            group = group.mediaTrackGroup,
                            trackIndex = i,
                            label = title,
                            isSelected = group.isTrackSelected(i)
                        )
                    )
                }
            }
        }
        audioTracks = audios
        subtitleTracks = subs
        subtitlesDisabled = exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                wantsPlayback = playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                }
            }

            override fun onRenderedFirstFrame() {
                if (com.dlna.rucinema.BuildConfig.DEBUG) android.util.Log.i("RuCinemaPlayer", "First video frame")
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTrackLists(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
                    if (retries < 2) {
                        retries++
                        retryPending = true
                        isBuffering = true
                    } else {
                        isBuffering = false
                        playerError = "Не удалось прочитать поток. Проверьте соединение и доступность источника."
                    }
                } else playerError = "Формат видео не поддерживается встроенным декодером (${error.errorCodeName}). Откройте поток во внешнем плеере (Vimu / VLC)."
                showOsd = true
            }
        }

        exoPlayer.addListener(listener)
        onDispose {
            val finalPos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val finalDur = exoPlayer.duration.coerceAtLeast(0L)
            if (finalPos > 5_000L && finalDur > 0) onSaveProgress(finalPos, finalDur)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(streamUrl, retryPending, wantsPlayback) {
        if (retryPending && wantsPlayback) {
            delay(1000L * retries)
            retryPending = false
            exoPlayer.prepare()
        }
    }

    LaunchedEffect(streamUrl) {
        retries = 0
        retryPending = false
        playerError = null
        isBuffering = true
        val uri = streamUrl.toUri()
        val item = MediaItem.fromUri(uri)
        if (uri.host == "127.0.0.1" && uri.path?.startsWith("/stream/") == true) {
            // The local Range server waits up to 30 s for a verified piece. A shorter
            // client timeout would cancel the range and restart the exact same wait.
            val http = DefaultHttpDataSource.Factory().setReadTimeoutMs(35_000)
            val source = DefaultMediaSourceFactory(http).createMediaSource(item)
            exoPlayer.setMediaSource(source, initialPositionMs)
        } else {
            exoPlayer.setMediaItem(item, initialPositionMs)
        }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        showOsd = true
        osdInteractionTick++
    }

    LaunchedEffect(streamUrl, pendingSeek) {
        val target = pendingSeek
        if (target >= 0L) {
            // Repeated D-pad presses update the preview but issue one Range request.
            delay(220L)
            val needsRange = target !in exoPlayer.currentPosition..exoPlayer.bufferedPosition
            if (needsRange && exoPlayer.isCurrentMediaItemSeekable) {
                // A blocking HTTP read may otherwise hold up Media3's loader until timeout.
                cancelPendingRead(streamUrl)
            }
            exoPlayer.seekTo(target)
            bufferedMs = exoPlayer.totalBufferedDuration.coerceAtLeast(0L)
            pendingSeek = -1L
        }
    }

    LaunchedEffect(exoPlayer, streamUrl) {
        var ticks = 0
        while (true) {
            if (pendingSeek < 0L) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                bufferedMs = exoPlayer.totalBufferedDuration.coerceAtLeast(0L)
            }
            val dur = exoPlayer.duration
            if (dur > 0L) durationMs = dur
            ticks++
            if (pendingSeek < 0L && ticks % 10 == 0 && positionMs > 10_000L && durationMs > 0) {
                onSaveProgress(positionMs, durationMs)
            }
            delay(1000)
        }
    }

    LaunchedEffect(streamUrl, isBuffering, wantsPlayback, retries) {
        if (retries > 0 && !isBuffering && wantsPlayback) {
            delay(30_000)
            if (exoPlayer.isPlaying) retries = 0
        }
    }

    LaunchedEffect(showOsd, osdInteractionTick, wantsPlayback, isBuffering, activeSheet, playerError) {
        if (showOsd && wantsPlayback && !isBuffering && activeSheet == PlayerSideSheet.NONE && playerError == null) {
            delay(5500)
            showOsd = false
        }
    }

    // Route D-Pad focus to the active interactive surface whenever HUD/sheet/error state changes
    LaunchedEffect(showOsd, activeSheet, playerError) {
        when {
            playerError != null -> runCatching { errorFocusRequester.requestFocus() }
            activeSheet == PlayerSideSheet.EPISODES -> Unit
            activeSheet != PlayerSideSheet.NONE -> runCatching { sideSheetFocusRequester.requestFocus() }
            !showOsd -> {
                returnFocus = playPauseFocusRequester
                rootFocusRequester.requestFocus()
            }
        }
    }

    BackHandler {
        when {
            activeSheet != PlayerSideSheet.NONE -> activeSheet = PlayerSideSheet.NONE
            showOsd && playerError == null -> {
                showOsd = false
            }
            else -> {
                onSaveProgress(exoPlayer.currentPosition.coerceAtLeast(0L), exoPlayer.duration.coerceAtLeast(0L))
                onExitPlayer()
            }
        }
    }

    fun seekRelative(deltaMs: Long) {
        val base = if (pendingSeek >= 0L) pendingSeek else exoPlayer.currentPosition
        val target = (base + deltaMs)
            .coerceAtLeast(0L)
            .let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
        pendingSeek = target
        bufferedMs = 0L
        positionMs = target
        showOsd = true
        osdInteractionTick++
    }

    val currentIdxInList = remember(allFiles, activeFile) {
        allFiles.indexOfFirst { it.index == activeFile.index }
    }
    val nextEpisodeFile = if (currentIdxInList >= 0 && currentIdxInList + 1 < allFiles.size) {
        allFiles[currentIdxInList + 1]
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                osdInteractionTick++

                if (!showOsd && activeSheet == PlayerSideSheet.NONE) {
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            if (exoPlayer.playWhenReady) exoPlayer.pause() else exoPlayer.play()
                            showOsd = true
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            seekRelative(-15_000L)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT,
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            seekRelative(+15_000L)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_MENU -> {
                            showOsd = true
                            true
                        }
                        else -> false
                    }
                } else {
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            if (exoPlayer.playWhenReady) exoPlayer.pause() else exoPlayer.play()
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            seekRelative(-15_000L)
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            seekRelative(+15_000L)
                            true
                        }
                        else -> false
                    }
                }
            }
    ) {
        // Keep the focus tree stable while the controls fade out. Adding a focus
        // target to their parent during the transition breaks Compose focus traversal.
        Spacer(
            Modifier
                .fillMaxSize()
                .focusRequester(rootFocusRequester)
                .focusProperties { canFocus = !showOsd && activeSheet == PlayerSideSheet.NONE && playerError == null }
                .focusable()
        )
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    player = exoPlayer
                    keepScreenOn = true
                    // Prevent Android PlayerView from stealing TV D-Pad focus from Compose HUD controls
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    this.resizeMode = resizeMode
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
                view.resizeMode = resizeMode
            },
            modifier = Modifier.fillMaxSize()
        )

        if ((isBuffering || retryPending) && wantsPlayback && playerError == null) {
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(50))
                    .background(CinemaColors.GlassDock)
                    .border(1.dp, CinemaColors.GlassStrokeBright, RoundedCornerShape(50))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    color = CinemaColors.Crimson,
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = when {
                        retryPending -> "Буферизация • Переподключение $retries/2"
                        liveStats.stalledNoPeersSeconds >= 5 -> "Буферизация • Поиск пиров • ${liveStats.stalledNoPeersSeconds} с"
                        else -> "Буферизация • Запас ${bufferedMs / 1000} с • ${liveStats.speedFormatted} • Пиры ${liveStats.peers}"
                    },
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (playerError != null) {
            BentoCard(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(560.dp)
                    .focusProperties { onExit = { cancelFocusChange() } }
                    .focusGroup(),
                title = "Ошибка воспроизведения",
                accentColor = CinemaColors.Crimson
            ) {
                Text(text = playerError.orEmpty(), color = Color.White, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvActionButton(
                        text = "Открыть в Vimu / VLC",
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        isPrimary = true,
                        modifier = Modifier.focusRequester(errorFocusRequester),
                        onClick = { onOpenInExternalPlayer(positionMs) }
                    )
                    TvActionButton(text = "Выйти", onClick = onExitPlayer)
                }
            }
        }

        // 2026 Floating Spatial Glass Player HUD
        AnimatedVisibility(
            visible = showOsd,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            // Request focus only once the animated controls are mounted.
            LaunchedEffect(showOsd, activeSheet, playerError) {
                if (showOsd && activeSheet == PlayerSideSheet.NONE && playerError == null) {
                    returnFocus.requestFocus()
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp, vertical = 22.dp)
            ) {
                // Floating Top Glass Capsule Header
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(CinemaColors.GlassDock)
                        .border(1.dp, CinemaColors.GlassStrokeBright, RoundedCornerShape(20.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = movieTitle,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val epSub = activeFile.episodeLabel ?: activeFile.name
                        Text(
                            text = "Запас ${bufferedMs / 1000} с  •  ${activeFile.formattedSize}  •  $epSub",
                            color = CinemaColors.TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.width(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (activeFile.name.endsWith(".avi", ignoreCase = true)) {
                            CinemaBadge(
                                text = "AVI (XviD) • при артефактах → Vimu/VLC",
                                backgroundColor = Color(0x33F97316),
                                textColor = Color(0xFFFDBA74)
                            )
                        }
                        CinemaBadge(
                            text = "⚡ ${liveStats.speedFormatted}",
                            backgroundColor = Color(0x2634D399),
                            textColor = CinemaColors.Emerald
                        )
                        CinemaBadge(
                            text = "Пиры ${liveStats.peers}",
                            backgroundColor = Color.White.copy(alpha = 0.08f),
                            textColor = CinemaColors.IceBlue
                        )
                        CinemaBadge(
                            text = liveStats.engineName,
                            backgroundColor = Color(0x26FBBF24),
                            textColor = CinemaColors.Gold
                        )
                    }
                }

                // Floating Bottom Glass Transport Deck (focusable timeline scrubber + D-Pad button bar)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(CinemaColors.GlassDock)
                        .border(1.dp, CinemaColors.GlassStrokeBright, RoundedCornerShape(24.dp))
                        .padding(horizontal = 22.dp, vertical = 16.dp)
                ) {
                    val progressFraction = if (durationMs > 0L) {
                        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val timelineInteraction = remember { MutableInteractionSource() }
                    val timelineFocused by timelineInteraction.collectIsFocusedAsState()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (timelineFocused) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                            .border(
                                width = if (timelineFocused) 1.5.dp else 0.dp,
                                color = if (timelineFocused) Color.White else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .focusRequester(timelineFocusRequester)
                            .focusProperties { down = playPauseFocusRequester }
                            .onPreviewKeyEvent { ev ->
                                if (ev.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                                when (ev.nativeKeyEvent.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                                        seekRelative(-30_000L)
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                        seekRelative(+30_000L)
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_CENTER,
                                    KeyEvent.KEYCODE_ENTER -> {
                                        if (exoPlayer.playWhenReady) exoPlayer.pause() else exoPlayer.play()
                                        osdInteractionTick++
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable(interactionSource = timelineInteraction)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = formatDuration(positionMs),
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("player_position")
                        )
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier
                                .weight(1f)
                                .height(if (timelineFocused) 8.dp else 6.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = if (timelineFocused) Color.White else CinemaColors.CrimsonBright,
                            trackColor = Color.White.copy(alpha = 0.22f)
                        )
                        Text(
                            text = if (timelineFocused) "◀ -30с / +30с ▶  ${formatDuration(durationMs)}" else formatDuration(durationMs),
                            color = if (timelineFocused) Color.White else CinemaColors.TextSecondary,
                            fontSize = 12.5.sp
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    // Separate playback and settings so episode controls cannot squeeze out Exit.
                    val lastTransport = remember { FocusRequester() }
                    val endOfRow = Modifier.focusRequester(lastTransport).focusProperties {
                        right = sheetButtons.getValue(PlayerSideSheet.AUDIO)
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.focusProperties { up = timelineFocusRequester }
                                .horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TvActionButton(
                                text = if (wantsPlayback) "Пауза" else "Играть",
                                icon = if (wantsPlayback) Icons.Default.Pause else Icons.Default.PlayArrow,
                                isPrimary = true,
                                compact = true,
                                modifier = Modifier.focusRequester(playPauseFocusRequester),
                                onClick = {
                                    if (exoPlayer.playWhenReady) exoPlayer.pause() else exoPlayer.play()
                                }
                            )
                            TvActionButton(
                                text = "-15с",
                                icon = Icons.Default.FastRewind,
                                compact = true,
                                onClick = { seekRelative(-15_000L) }
                            )
                            TvActionButton(
                                text = "+15с",
                                modifier = if (nextEpisodeFile == null) endOfRow else Modifier,
                                icon = Icons.Default.FastForward,
                                compact = true,
                                onClick = { seekRelative(+15_000L) }
                            )
                            if (nextEpisodeFile != null) {
                                TvActionButton(
                                    text = "След. серия",
                                    modifier = endOfRow,
                                    icon = Icons.Default.SkipNext,
                                    compact = true,
                                    onClick = {
                                        onSaveProgress(positionMs, durationMs)
                                        onSwitchEpisode(nextEpisodeFile)
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TvActionButton(
                                text = "Аудио (${audioTracks.size})",
                                icon = Icons.Default.Audiotrack,
                                modifier = Modifier.focusRequester(sheetButtons.getValue(PlayerSideSheet.AUDIO))
                                    .focusProperties { left = lastTransport },
                                isSelected = activeSheet == PlayerSideSheet.AUDIO,
                                compact = true,
                                onClick = {
                                    returnFocus = sheetButtons.getValue(PlayerSideSheet.AUDIO)
                                    activeSheet = PlayerSideSheet.AUDIO
                                }
                            )
                            TvActionButton(
                                text = "Субтитры",
                                icon = Icons.Default.Subtitles,
                                modifier = Modifier.focusRequester(sheetButtons.getValue(PlayerSideSheet.SUBTITLES)),
                                isSelected = activeSheet == PlayerSideSheet.SUBTITLES,
                                compact = true,
                                onClick = {
                                    returnFocus = sheetButtons.getValue(PlayerSideSheet.SUBTITLES)
                                    activeSheet = PlayerSideSheet.SUBTITLES
                                }
                            )
                            if (allFiles.size > 1) {
                                TvActionButton(
                                    text = "Серии (${allFiles.size})",
                                    icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                                    modifier = Modifier.focusRequester(sheetButtons.getValue(PlayerSideSheet.EPISODES)),
                                    isSelected = activeSheet == PlayerSideSheet.EPISODES,
                                    compact = true,
                                    onClick = {
                                        returnFocus = sheetButtons.getValue(PlayerSideSheet.EPISODES)
                                        activeSheet = PlayerSideSheet.EPISODES
                                    }
                                )
                            }
                            TvActionButton(
                                text = when (resizeMode) {
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Заполнить"
                                    AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Растянуть"
                                    else -> "Оригинал"
                                },
                                icon = Icons.Default.AspectRatio,
                                compact = true,
                                onClick = {
                                    resizeMode = when (resizeMode) {
                                        AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    }
                                }
                            )
                            TvActionButton(
                                text = "Vimu/VLC",
                                icon = Icons.AutoMirrored.Filled.OpenInNew,
                                compact = true,
                                onClick = {
                                    exoPlayer.pause()
                                    onOpenInExternalPlayer(positionMs)
                                }
                            )
                            TvActionButton(
                                text = "Выход",
                                icon = Icons.Default.Close,
                                compact = true,
                                onClick = {
                                    onSaveProgress(positionMs, durationMs)
                                    onExitPlayer()
                                }
                            )
                        }
                    }
                }
            }
        }

        // Floating Glass Side Drawer for Audio / Subtitles / Episodes (traps D-Pad focus cleanly while open)
        if (activeSheet != PlayerSideSheet.NONE) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(20.dp)
                    .width(if (activeSheet == PlayerSideSheet.EPISODES) 520.dp else 400.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(24.dp))
                    .background(CinemaColors.Surface.copy(alpha = 0.96f))
                    .border(1.dp, CinemaColors.GlassStrokeBright, RoundedCornerShape(24.dp))
                    .focusProperties { onExit = { cancelFocusChange() } }
                    .focusGroup()
                    .padding(22.dp)
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (activeSheet) {
                                PlayerSideSheet.AUDIO -> "Аудиодорожки"
                                PlayerSideSheet.SUBTITLES -> "Субтитры"
                                PlayerSideSheet.EPISODES -> "Список серий"
                                PlayerSideSheet.NONE -> ""
                            },
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        TvActionButton(
                            text = "Закрыть",
                            compact = true,
                            modifier = Modifier.then(
                                if (activeSheet == PlayerSideSheet.AUDIO && audioTracks.isEmpty()) {
                                    Modifier.focusRequester(sideSheetFocusRequester)
                                } else {
                                    Modifier
                                }
                            ),
                            onClick = { activeSheet = PlayerSideSheet.NONE }
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    when (activeSheet) {
                        PlayerSideSheet.AUDIO -> {
                            if (audioTracks.isEmpty()) {
                                Text("Дополнительные аудиодорожки не найдены", color = CinemaColors.TextSecondary)
                            } else {
                                LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 12.dp)
                                ) {
                                    itemsIndexed(audioTracks) { idx, track ->
                                        TvActionButton(
                                            text = track.label,
                                            isSelected = track.isSelected,
                                            onClick = {
                                                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                    .buildUpon()
                                                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                                    .setOverrideForType(TrackSelectionOverride(track.group, track.trackIndex))
                                                    .build()
                                                activeSheet = PlayerSideSheet.NONE
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(if (idx == 0) Modifier.focusRequester(sideSheetFocusRequester) else Modifier)
                                        )
                                    }
                                }
                            }
                        }

                        PlayerSideSheet.SUBTITLES -> {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 12.dp)
                            ) {
                                item {
                                    TvActionButton(
                                        text = "Отключить субтитры",
                                        isSelected = subtitlesDisabled || subtitleTracks.none { it.isSelected },
                                        onClick = {
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                                .build()
                                            subtitlesDisabled = true
                                            activeSheet = PlayerSideSheet.NONE
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(sideSheetFocusRequester)
                                    )
                                }
                                items(subtitleTracks) { sub ->
                                    TvActionButton(
                                        text = sub.label,
                                        isSelected = !subtitlesDisabled && sub.isSelected,
                                        onClick = {
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                .setOverrideForType(TrackSelectionOverride(sub.group, sub.trackIndex))
                                                .build()
                                            subtitlesDisabled = false
                                            activeSheet = PlayerSideSheet.NONE
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        PlayerSideSheet.EPISODES -> {
                            com.dlna.rucinema.ui.components.EpisodePicker(
                                allFiles, episodeHistory, activeFile.index, playing = true
                            ) { file ->
                                activeSheet = PlayerSideSheet.NONE
                                if (file.index != activeFile.index) {
                                    onSaveProgress(positionMs, durationMs)
                                    onSwitchEpisode(file)
                                }
                            }
                        }

                        PlayerSideSheet.NONE -> Unit
                    }
                }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0L) String.format(Locale.ROOT, "%d:%02d:%02d", hours, mins, secs) else String.format(Locale.ROOT, "%02d:%02d", mins, secs)
}
