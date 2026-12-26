package com.dlna.rucinema.data

import com.dlna.rucinema.data.model.WatchHistoryItem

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
