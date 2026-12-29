package com.dlna.rucinema.data

import com.dlna.rucinema.data.model.WatchHistoryItem
import java.util.Locale

internal fun List<WatchHistoryItem>.record(item: WatchHistoryItem): List<WatchHistoryItem> {
    val topics = mutableSetOf<String>()
    return (sequenceOf(item) + asSequence())
        .distinctBy { it.release.topicId to it.lastFileIndex }
        .filter { it.release.topicId in topics || (topics.size < 30 && topics.add(it.release.topicId)) }
        .take(150)
        .toList()
}

internal fun List<WatchHistoryItem>.recentReleases() = distinctBy { it.release.topicId }

internal fun WatchHistoryItem.resumePosition(): Long =
    if (positionMs <= 10_000 || (durationMs > 0 && positionMs >= durationMs - 15_000)) 0 else positionMs

internal val WatchHistoryItem.finished: Boolean
    get() = durationMs > 0 && positionMs > 10_000 && positionMs >= durationMs - 15_000

internal val WatchHistoryItem.fraction: Float?
    get() = when {
        finished -> 1f
        durationMs <= 0 -> null
        else -> (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    }

internal fun Long.playTime(): String {
    val seconds = coerceAtLeast(0) / 1000
    val minutes = seconds / 60
    return if (minutes >= 60) "%d:%02d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60, seconds % 60)
    else "%d:%02d".format(Locale.ROOT, minutes, seconds % 60)
}

internal fun WatchHistoryItem.progressLabel(): String = when {
    finished -> "Просмотрено"
    positionMs <= 10_000 -> "С начала"
    durationMs > 0 -> "${positionMs.playTime()} из ${durationMs.playTime()}"
    else -> "С ${positionMs.playTime()}"
}

// Only one card per topic. Use the actual next file index, never index + 1.
internal fun List<WatchHistoryItem>.continueWatching(): List<WatchHistoryItem> =
    groupBy { it.release.topicId }.values.mapNotNull { entries ->
        val latest = entries.firstOrNull { it.positionMs > 10_000 } ?: return@mapNotNull null
        if (!latest.finished) return@mapNotNull latest
        val next = latest.nextFileIndex ?: return@mapNotNull null
        val saved = entries.firstOrNull { it.lastFileIndex == next }
        if (saved?.finished == true) return@mapNotNull null
        saved ?: latest.copy(lastFileIndex = next, lastFileName = latest.nextFileName,
            positionMs = 0, durationMs = 0, nextFileIndex = null, nextFileName = "")
    }
