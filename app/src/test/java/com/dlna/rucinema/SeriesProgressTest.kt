package com.dlna.rucinema

import com.dlna.rucinema.data.*
import com.dlna.rucinema.data.model.*
import com.dlna.rucinema.torrent.EpisodeNameParser
import org.junit.Assert.*
import org.junit.Test

class SeriesProgressTest {
    private val show = ReleaseItem("series", "Series", "Series", isSeries = true)
    private val episode = WatchHistoryItem(show, 4, "Сезон 1 • Серия 02", 60000, 120000,
        nextFileIndex = 17, nextFileName = "Сезон 2 • Серия 01")

    @Test fun resolvesSeasonFoldersAndEpisodeNames() {
        for (path in listOf("A.S02E07.mkv", "A.2x07.mp4", "Сезон 2/07. Заголовок.mkv",
            "Season 02\\Episode 7.mkv", "2 сезон/7 серия.mkv", "S02/E07.mkv")) {
            assertEquals(path, "Сезон 2 • Серия 07", EpisodeNameParser.extractEpisodeLabel(path))
        }
        assertNull(EpisodeNameParser.extractEpisodeLabel("Movie.1920x1080.x264.mkv"))
        assertEquals("Серия 10", EpisodeNameParser.extractEpisodeLabel("Серия 10.mp4"))
    }

    @Test fun sortsEpisodesAcrossFoldersWithoutRenumberingFiles() {
        val files = listOf("A.S02E01.mkv", "Сезон 1/10.mp4", "Сезон 1/2.mp4", "Extra.mkv")
            .mapIndexed { i, path -> TorrentVideoFile(i, path.substringAfterLast('/'), path, 12) }
        assertEquals(listOf(2, 1, 0, 3), EpisodeNameParser.filterAndSortVideoFiles(files).map { it.index })
    }

    @Test fun unfinishedEntriesKeepRealProgressAndUnknownDuration() {
        assertEquals(.5f, episode.fraction)
        assertEquals("1:00 из 2:00", episode.progressLabel())
        val unknown = episode.copy(durationMs = 0)
        assertNull(unknown.fraction)
        assertEquals(60000L, listOf(unknown).continueWatching().single().resumePosition())
        assertEquals("1:02:03", 3723000L.playTime())
    }

    @Test fun completedEpisodeSuggestsNextAcrossSeasonBoundaryWithoutAddingHistory() {
        val entries = listOf(episode.copy(positionMs = 114000))
        val next = entries.continueWatching().single()
        assertEquals(17, next.lastFileIndex)
        assertEquals("Сезон 2 • Серия 01", next.lastFileName)
        assertEquals(0L, next.resumePosition())
        assertEquals(4, entries.single().lastFileIndex)
    }

    @Test fun respectsPreviousProgressForNextEpisode() {
        val next = episode.copy(lastFileIndex = 17, nextFileIndex = null)
        val done = episode.copy(positionMs = 120000)
        assertEquals(next, listOf(done, next).continueWatching().single())
        assertTrue(listOf(done, next.copy(positionMs = 120000)).continueWatching().isEmpty())
    }

    @Test fun skipsCompletedMoviesAndAccidentalStartsWithoutLosingHistory() {
        val done = episode.copy(nextFileIndex = null, positionMs = 119000)
        assertTrue(listOf(done).continueWatching().isEmpty())
        val history = listOf(episode.copy(positionMs = 5000, lastFileIndex = 2), episode)
        assertEquals(episode, history.continueWatching().single())
        assertEquals(2, history.size)
    }
}
