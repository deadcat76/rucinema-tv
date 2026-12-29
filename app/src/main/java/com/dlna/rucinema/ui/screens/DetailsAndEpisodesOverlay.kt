package com.dlna.rucinema.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dlna.rucinema.data.fraction
import com.dlna.rucinema.data.progressLabel
import com.dlna.rucinema.ui.components.EpisodePicker
import com.dlna.rucinema.ui.components.WatchBar
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.torrent.TorrentSessionState
import com.dlna.rucinema.ui.components.BentoCard
import com.dlna.rucinema.ui.components.CinemaBadge
import com.dlna.rucinema.ui.components.TvActionButton
import com.dlna.rucinema.ui.theme.CinemaColors
import androidx.compose.ui.platform.LocalConfiguration

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TopicDetailOverlay(
    baseItem: ReleaseItem,
    details: TopicDetails?,
    isLoadingDetails: Boolean,
    detailsError: String?,
    isFavorite: Boolean,
    historyEntry: WatchHistoryItem?,
    onPlayBuiltIn: (TopicDetails, Int?) -> Unit,
    onPlayExternal: (TopicDetails, Int?) -> Unit,
    onToggleFavorite: (ReleaseItem) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val effectiveItem = details?.release ?: baseItem
    val poster = details?.posterUrl ?: effectiveItem.posterUrl
    val aura = remember(effectiveItem.topicId) {
        CinemaColors.ambientAura(effectiveItem.cleanTitle.hashCode())
    }
    val playFocusRequester = remember(effectiveItem.topicId) { FocusRequester() }
    val favoriteFocusRequester = remember(effectiveItem.topicId) { FocusRequester() }
    val scrollState = rememberScrollState()

    // Immediately pull TV D-Pad focus into this overlay (and onto Play as soon as topic details load)
    LaunchedEffect(effectiveItem.topicId, details != null, isLoadingDetails) {
        if (!isLoadingDetails && details != null) {
            runCatching { playFocusRequester.requestFocus() }
        } else {
            runCatching { favoriteFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.Background)
            .focusProperties {
                // Keep D-Pad Up/Down/Left/Right trapped inside this modal overlay (never leak to HomeScreen behind it)
                onExit = { cancelFocusChange() }
            }
            .focusGroup()
    ) {
        // 2026 Immersive Ambient Backdrop Artwork + Aura
        if (!poster.isNullOrBlank()) {
            AsyncImage(
                model = poster,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxWidth(0.55f)
                    .fillMaxHeight()
                    .alpha(0.24f)
            )
        }
        Box(modifier = Modifier.fillMaxSize().background(aura))
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to CinemaColors.Background,
                        0.55f to CinemaColors.Background.copy(alpha = 0.94f),
                        1.0f to CinemaColors.Background.copy(alpha = 0.78f)
                    )
                )
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 40.dp, vertical = 26.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp)
        ) {
            // Left Floating Spatial Poster Column
            Column(
                modifier = Modifier.width(232.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .width(232.dp)
                        .height(342.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(CinemaColors.SurfaceElevated)
                        .border(1.dp, CinemaColors.GlassStrokeBright, RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!poster.isNullOrBlank()) {
                        AsyncImage(
                            model = poster,
                            contentDescription = effectiveItem.cleanTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = effectiveItem.cleanTitle,
                            color = CinemaColors.TextSecondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CinemaBadge(
                        text = "● ${effectiveItem.seeders} сидов",
                        backgroundColor = Color(0x2634D399),
                        textColor = CinemaColors.Emerald
                    )
                    if (effectiveItem.sizeText.isNotBlank()) {
                        CinemaBadge(
                            text = effectiveItem.sizeText,
                            backgroundColor = Color.White.copy(alpha = 0.08f)
                        )
                    }
                }
            }

            // Right Cinema Info & Bento Specs Column
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(scrollState)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val is4k = effectiveItem.qualityBadge.contains("4K")
                    CinemaBadge(
                        text = effectiveItem.qualityBadge,
                        backgroundColor = if (is4k) CinemaColors.Gold else CinemaColors.Crimson,
                        textColor = if (is4k) CinemaColors.FocusInk else Color.White
                    )
                    effectiveItem.audioBadge?.let {
                        CinemaBadge(
                            text = it,
                            backgroundColor = Color.White.copy(alpha = 0.09f),
                            textColor = CinemaColors.IceBlue
                        )
                    }
                    effectiveItem.ratingKp?.let {
                        CinemaBadge(
                            text = "★ Кинопоиск $it",
                            backgroundColor = Color(0x29FBBF24),
                            textColor = CinemaColors.Gold
                        )
                    }
                    effectiveItem.ratingImdb?.let {
                        CinemaBadge(
                            text = "IMDb $it",
                            backgroundColor = Color(0x29FBBF24),
                            textColor = CinemaColors.Gold
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = effectiveItem.cleanTitle,
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold
                )

                val subHeader = listOfNotNull(
                    effectiveItem.originalTitle,
                    effectiveItem.year,
                    effectiveItem.countries,
                    effectiveItem.genres,
                    effectiveItem.seasonEpisodeInfo
                ).joinToString("  •  ")

                if (subHeader.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = subHeader,
                        color = CinemaColors.TextSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Spacer(Modifier.height(18.dp))

                if (historyEntry != null) {
                    val label = if (effectiveItem.isSeries) historyEntry.lastFileName else ""
                    Text(listOf(label, historyEntry.progressLabel()).filter { it.isNotBlank() }.joinToString("   •   "),
                        color = CinemaColors.Gold, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    historyEntry.fraction?.let {
                        Spacer(Modifier.height(7.dp))
                        WatchBar(it)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLoadingDetails) {
                        CircularProgressIndicator(
                            color = CinemaColors.Crimson,
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Загружаем данные раздачи и Magnet...",
                            color = CinemaColors.TextSecondary,
                            fontSize = 13.5.sp
                        )
                    } else if (details != null) {
                        val resumeIdx = historyEntry?.lastFileIndex
                        TvActionButton(
                            compact = true,
                            text = if (historyEntry != null && historyEntry.positionMs == 0L) {
                                "Следующая серия"
                            } else if (historyEntry != null) {
                                "Продолжить"
                            } else if (effectiveItem.isSeries) {
                                "Выбрать серию"
                            } else {
                                "Смотреть сейчас"
                            },
                            icon = Icons.Default.PlayArrow,
                            isPrimary = true,
                            modifier = Modifier.focusRequester(playFocusRequester),
                            onClick = { onPlayBuiltIn(details, resumeIdx) }
                        )

                        if (resumeIdx != null && (effectiveItem.isSeries || historyEntry.lastFileName.startsWith("Сезон "))) {
                            TvActionButton(text = "Все серии", compact = true, onClick = { onPlayBuiltIn(details, null) })
                        }
                        TvActionButton(
                            compact = true,
                            text = "Внешний плеер",
                            icon = Icons.AutoMirrored.Filled.OpenInNew,
                            onClick = { onPlayExternal(details, if (effectiveItem.isSeries) null else resumeIdx) }
                        )
                    }

                    TvActionButton(
                        compact = true,
                        text = if (isFavorite) "В избранном" else "В избранное",
                        icon = if (isFavorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        isSelected = isFavorite,
                        modifier = Modifier.focusRequester(favoriteFocusRequester),
                        onClick = { onToggleFavorite(effectiveItem) }
                    )

                    TvActionButton(
                        compact = true,
                        text = "Назад",
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        onClick = onClose
                    )
                }

                if (detailsError != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Ошибка загрузки карточки: $detailsError",
                        color = CinemaColors.CrimsonBright,
                        fontSize = 13.5.sp
                    )
                }

                if (details != null) {
                    if (details.description.isNotBlank()) {
                        Spacer(Modifier.height(18.dp))
                        val descInteraction = remember { MutableInteractionSource() }
                        val descFocused by descInteraction.collectIsFocusedAsState()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    if (descFocused) Color.White.copy(alpha = 0.08f)
                                    else Color.White.copy(alpha = 0.02f)
                                )
                                .border(
                                    width = if (descFocused) 1.5.dp else 1.dp,
                                    color = if (descFocused) Color.White.copy(alpha = 0.72f) else Color.Transparent,
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .focusable(interactionSource = descInteraction)
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = details.description,
                                color = CinemaColors.TextPrimary.copy(alpha = 0.92f),
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }

                    if (details.specs.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        val specsInteraction = remember { MutableInteractionSource() }
                        val specsFocused by specsInteraction.collectIsFocusedAsState()
                        BentoCard(
                            modifier = Modifier
                                .border(
                                    width = if (specsFocused) 1.5.dp else 0.dp,
                                    color = if (specsFocused) CinemaColors.IceBlue else Color.Transparent,
                                    shape = RoundedCornerShape(22.dp)
                                )
                                .focusable(interactionSource = specsInteraction),
                            title = "Параметры релиза",
                            accentColor = CinemaColors.IceBlue
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                details.specs.forEach { (k, v) ->
                                    Row {
                                        Text(
                                            text = "$k: ",
                                            color = CinemaColors.TextSecondary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = v,
                                            color = CinemaColors.TextPrimary,
                                            fontSize = 12.5.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (details.screenshots.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Кадры из раздачи",
                            color = CinemaColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp)
                        ) {
                            items(details.screenshots) { shotUrl ->
                                val shotInteraction = remember { MutableInteractionSource() }
                                val shotFocused by shotInteraction.collectIsFocusedAsState()
                                val shotScale by animateFloatAsState(
                                    targetValue = if (shotFocused) 1.05f else 1.0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    label = "shotScale"
                                )
                                AsyncImage(
                                    model = shotUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .scale(shotScale)
                                        .width(204.dp)
                                        .height(114.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(CinemaColors.SurfaceElevated)
                                        .border(
                                            width = if (shotFocused) 2.dp else 1.dp,
                                            color = if (shotFocused) Color.White else CinemaColors.GlassStroke,
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .focusable(interactionSource = shotInteraction)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = effectiveItem.rawTitle,
                        color = CinemaColors.TextMuted,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
fun TorrentLoadingAndEpisodesOverlay(
    sessionState: TorrentSessionState,
    lastWatchedFileIndex: Int?,
    episodeProgress: Map<Int, WatchHistoryItem>,
    onSelectFile: (TorrentVideoFile) -> Unit,
    onCancel: () -> Unit
) {
    if (sessionState is TorrentSessionState.Idle || sessionState is TorrentSessionState.Ready) return

    // The details screen traps focus inside its own group. Give the entire
    // stream flow a separate window so background controls cannot receive keys.
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        StreamDialogContent(sessionState, lastWatchedFileIndex, episodeProgress, onSelectFile, onCancel)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun StreamDialogContent(
    sessionState: TorrentSessionState,
    lastWatchedFileIndex: Int?,
    episodeProgress: Map<Int, WatchHistoryItem>,
    onSelectFile: (TorrentVideoFile) -> Unit,
    onCancel: () -> Unit
) {

    val modalPrimaryFocus = remember(sessionState::class) { FocusRequester() }
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(sessionState::class, windowFocused) {
        if (windowFocused && sessionState !is TorrentSessionState.AwaitingFileSelection) {
            androidx.compose.runtime.withFrameNanos { }
            modalPrimaryFocus.requestFocus()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.88f))
            .focusProperties { onExit = { cancelFocusChange() } }
            .focusGroup()
            .padding(40.dp),
        contentAlignment = Alignment.Center
    ) {
        when (sessionState) {
            is TorrentSessionState.ResolvingMetadata -> {
                BentoCard(
                    modifier = Modifier.width(540.dp),
                    title = "Подготовка торрент-потока",
                    subtitle = sessionState.sourceLabel,
                    accentColor = CinemaColors.Crimson
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = CinemaColors.Crimson,
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 3.dp
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = sessionState.title,
                            color = Color.White,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    TvActionButton(
                        text = "Отмена",
                        modifier = Modifier.focusRequester(modalPrimaryFocus),
                        onClick = onCancel
                    )
                }
            }

            is TorrentSessionState.AwaitingFileSelection -> {
                Column(Modifier.width(710.dp).fillMaxHeight().clip(RoundedCornerShape(24.dp))
                    .background(CinemaColors.Surface).padding(22.dp)) {
                    Text(sessionState.title, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(13.dp))
                    EpisodePicker(sessionState.files, episodeProgress, lastWatchedFileIndex, false, onSelectFile)
                }
            }

            is TorrentSessionState.Buffering -> {
                BentoCard(
                    modifier = Modifier.width(620.dp),
                    title = "Предварительная буферизация",
                    subtitle = sessionState.file.episodeLabel ?: sessionState.file.name,
                    accentColor = CinemaColors.Gold
                ) {
                    LinearProgressIndicator(
                        progress = { sessionState.stats.bufferPercent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = CinemaColors.Crimson,
                        trackColor = Color.White.copy(alpha = 0.12f)
                    )
                    Spacer(Modifier.height(12.dp))
                    val stats = sessionState.stats
                    val bufferSize = "%.1f из %.1f МБ".format(
                        LocalConfiguration.current.locales[0], stats.bufferedBytes / 1048576.0, stats.targetBufferBytes / 1048576.0
                    )
                    Text(
                        text = "${stats.bufferPercent}%  •  $bufferSize   •   ⚡ ${stats.speedFormatted}   •   " +
                            "Пиры: ${stats.peers} (Сиды: ${stats.seeds})",
                        color = CinemaColors.IceBlue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    if (sessionState.stats.stalledNoPeersSeconds >= 8 && sessionState.stats.peers == 0) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Пока нет подключённых пиров. Проверьте сеть или выберите другую раздачу.",
                            color = CinemaColors.Gold,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }

                    Spacer(Modifier.height(18.dp))
                    TvActionButton(
                        text = "Остановить",
                        modifier = Modifier.focusRequester(modalPrimaryFocus),
                        onClick = onCancel
                    )
                }
            }

            is TorrentSessionState.Error -> {
                BentoCard(
                    modifier = Modifier.width(540.dp),
                    title = "Не удалось запустить поток",
                    accentColor = CinemaColors.Crimson
                ) {
                    Text(
                        text = sessionState.message,
                        color = CinemaColors.TextPrimary,
                        fontSize = 13.5.sp
                    )
                    Spacer(Modifier.height(18.dp))
                    TvActionButton(
                        text = "Закрыть",
                        isPrimary = true,
                        modifier = Modifier.focusRequester(modalPrimaryFocus),
                        onClick = onCancel
                    )
                }
            }

            else -> Unit
        }
    }
}
