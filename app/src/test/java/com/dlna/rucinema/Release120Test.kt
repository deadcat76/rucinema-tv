package com.dlna.rucinema

import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.data.resumePosition
import com.dlna.rucinema.torrent.MIB
import com.dlna.rucinema.torrent.OpeningPlan
import com.dlna.rucinema.ui.screens.matchesFilter
import org.junit.Assert.*
import org.junit.Test

class Release120Test {
    private val item = ReleaseItem("1", "Тест / 2160p", "Тест")

    @Test fun uhdFilterAcceptsCommonNames() {
        for (tag in listOf("4k", "UHD", "2160p")) assertTrue(item.copy(rawTitle = tag).matchesFilter("4K"))
        assertFalse(item.copy(rawTitle = "1080p").matchesFilter("4K"))
        assertTrue(item.copy(audioBadge = "Дубляж").matchesFilter("Дубляж"))
    }

    @Test fun initialSeekSkipsCreditsAndAccidentalStarts() {
        val history = WatchHistoryItem(item, durationMs = 100000)
        assertEquals(0L, history.copy(positionMs = 3000).resumePosition())
        assertEquals(42000L, history.copy(positionMs = 42000).resumePosition())
        assertEquals(0L, history.copy(positionMs = 86000).resumePosition())
    }

    @Test fun resumeNeedsOnlyHeaderBeforeSeek() {
        assertEquals(OpeningPlan(1, 4*MIB), OpeningPlan.create(3000*MIB, 0, 4*MIB, 20, true))
        assertEquals(OpeningPlan(2, 8*MIB), OpeningPlan.create(3000*MIB, 0, 4*MIB, 20, false))
    }

    @Test fun fileBoundaryDoesNotCountPreviousEpisode() {
        assertEquals(OpeningPlan(3, 9*MIB), OpeningPlan.create(100*MIB, 3*MIB, 4*MIB, 20, false))
        assertEquals(OpeningPlan(1, MIB), OpeningPlan.create(MIB, 3*MIB, 4*MIB, 20, false))
    }

    @Test fun largeFilesAndUserCeiling() {
        assertEquals(20*MIB, OpeningPlan.create(50000*MIB, 0, 2*MIB, 20, false).bytes)
        assertEquals(8*MIB, OpeningPlan.create(50000*MIB, 0, 2*MIB, 8, false).bytes)
    }
}
