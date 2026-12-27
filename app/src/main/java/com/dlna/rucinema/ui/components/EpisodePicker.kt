package com.dlna.rucinema.ui.components

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlna.rucinema.data.finished
import com.dlna.rucinema.data.fraction
import com.dlna.rucinema.data.progressLabel
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.torrent.EpisodeNameParser
import com.dlna.rucinema.ui.theme.CinemaColors

@Composable
internal fun WatchBar(fraction: Float, light: Boolean = false) {
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50))
        .background(if (light) Color.Black.copy(alpha = .14f) else Color.White.copy(alpha = .23f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f))
            .background(if (fraction >= 1f) CinemaColors.Emerald else CinemaColors.CrimsonBright))
    }
}

@Composable
internal fun EpisodePicker(
    files: List<TorrentVideoFile>,
    history: Map<Int, WatchHistoryItem>,
    current: Int?,
    playing: Boolean,
    onSelect: (TorrentVideoFile) -> Unit
) {
    if (files.isEmpty()) {
        Text("Нет доступных видеофайлов", color = CinemaColors.TextSecondary)
        return
    }
    val groups = remember(files) {
        files.groupBy { EpisodeNameParser.parseEpisode(it.relativePath)?.season }
            .entries.sortedBy { it.key ?: Int.MAX_VALUE }
    }
    val positions = remember(files) { mutableMapOf<Int, Int>() }
    var season by remember(files) {
        mutableIntStateOf(groups.indexOfFirst { group -> group.value.any { it.index == current } }.coerceAtLeast(0))
    }
    val group = groups[season]
    val rows = group.value
    val completed = rows.count { history[it.index]?.finished == true }
    val seasonLabel = when (val number = group.key) {
        null -> if (groups.size == 1) "Все файлы" else "Другие файлы"
        0 -> "Спецвыпуски"
        else -> "Сезон $number"
    }
    Column(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val direction = when (key.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return@onPreviewKeyEvent false
        }
        if (key.action == KeyEvent.ACTION_DOWN) season = (season + direction).coerceIn(groups.indices)
        true
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(12.dp)).background(CinemaColors.SurfaceElevated)
                .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                if (groups.size > 1) Text("‹   ", color = if (season > 0) CinemaColors.Gold else CinemaColors.TextMuted, fontSize = 18.sp)
                Text(seasonLabel, color = CinemaColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (groups.size > 1) Text("   ›", color = if (season < groups.lastIndex) CinemaColors.Gold else CinemaColors.TextMuted, fontSize = 18.sp)
            }
            Spacer(Modifier.weight(1f))
            Text("Просмотрено  $completed / ${rows.size}", fontSize = 12.sp, color = CinemaColors.TextSecondary)
        }
        Spacer(Modifier.height(10.dp))
        key(files, season) {
            val page = season
            val start = remember {
                positions[page] ?: rows.indexOfFirst { it.index == current }.takeIf { it >= 0 }
                    ?: rows.indices.filter { rows[it].index in history }
                        .maxByOrNull { history.getValue(rows[it].index).updatedAtEpochMs } ?: 0
            }
            val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
            val focus = remember { FocusRequester() }
            LazyColumn(
                state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(rows, key = { _, file -> file.index }) { i, file ->
                    val saved = history[file.index]
                    val number = remember(file) { EpisodeNameParser.parseEpisode(file.relativePath)?.number }
                    var focused by remember { mutableStateOf(false) }
                    val primary = if (focused) CinemaColors.FocusInk else CinemaColors.TextPrimary
                    val secondary = if (focused) CinemaColors.SurfaceElevated else CinemaColors.TextSecondary
                    val isCurrent = current == file.index
                    val bg = when {
                        focused -> CinemaColors.FocusFill
                        isCurrent -> CinemaColors.Violet.copy(alpha = .2f)
                        else -> Color.White.copy(alpha = .055f)
                    }
                    Column(Modifier.fillMaxWidth().testTag("episode_${file.index}")
                        .then(if (i == start) Modifier.focusRequester(focus) else Modifier)
                        .onFocusChanged {
                            focused = it.isFocused
                            if (focused) positions[page] = i
                        }
                        .clip(RoundedCornerShape(14.dp)).background(bg)
                        .clickable { onSelect(file) }
                        .padding(horizontal = 14.dp, vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(number?.let { "Серия $it" } ?: file.episodeLabel ?: file.name,
                                modifier = Modifier.weight(1f), color = primary, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (isCurrent) Text(if (playing) "Сейчас" else "Вы смотрели", color = if (focused) CinemaColors.Crimson else CinemaColors.Gold,
                                fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
                            Text(saved?.progressLabel() ?: file.formattedSize,
                                color = if (!focused && saved?.finished == true) CinemaColors.Emerald else secondary,
                                fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        if (number != null || file.episodeLabel != null) {
                            Text(file.name, color = secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        saved?.fraction?.let {
                            Spacer(Modifier.height(5.dp))
                            WatchBar(it, focused)
                        }
                    }
                }
            }
            LaunchedEffect(list) {
                list.scrollToItem(start)
                withFrameNanos { }
                focus.requestFocus()
            }
        }
        Spacer(Modifier.height(9.dp))
        Text(if (groups.size > 1) "← →  сезон     ↑ ↓  серия     OK  выбрать" else "↑ ↓  выбрать     OK  открыть",
            fontSize = 12.sp, color = CinemaColors.TextSecondary)
    }
}
