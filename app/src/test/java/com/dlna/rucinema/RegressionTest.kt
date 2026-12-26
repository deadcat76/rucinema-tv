package com.dlna.rucinema

import com.dlna.rucinema.data.GuestCatalog
import com.dlna.rucinema.data.RecentCache
import com.dlna.rucinema.data.record
import com.dlna.rucinema.data.recentReleases
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.remote.RemoteAccess
import com.dlna.rucinema.torrent.PieceBudget
import com.dlna.rucinema.ui.ExternalLaunchGate
import org.junit.Assert.*
import org.junit.Test

class RegressionTest {
    private val movie = ReleaseItem("37", "Лёд-2 (2020)", "Лёд 2", originalTitle = "Ice Two")

    @Test fun remoteRoutesRequireCurrentKeyAndMethod() {
        val access = RemoteAccess()
        assertNull(access.route("/", "GET"))
        assertEquals("/", access.route(access.path, "GET"))
        for (route in listOf("/play", "/login", "/save-network")) {
            assertNull(access.route(route, "POST"))
            assertNull(access.route(access.path + route, "GET"))
            assertNull(RemoteAccess().route(access.path + route, "POST"))
            assertEquals(route, access.route(access.path + route, "POST"))
        }
    }

    @Test fun episodePositionsSurviveSwitchesWithoutDuplicatingCards() {
        val first = WatchHistoryItem(movie, 3, positionMs = 14000)
        val second = WatchHistoryItem(movie, 4, positionMs = 39000)
        val history = listOf(first).record(second).record(first.copy(positionMs = 52000))
        assertEquals(listOf(52000L, 39000L), history.map { it.positionMs })
        assertEquals(3, history.recentReleases().single().lastFileIndex)
    }

    @Test fun historyKeepsThirtyDistinctReleases() {
        val items = (0..35).map { WatchHistoryItem(movie.copy(topicId = it.toString())) }
        assertEquals(30, items.record(items.last()).size)
    }

    @Test fun handoffAndReadyCannotLaunchTwice() {
        val gate = ExternalLaunchGate()
        assertTrue(gate.claim("a"))
        assertFalse(gate.claim("a"))
        assertTrue(gate.claim("b"))
        gate.reset()
        assertTrue(gate.claim("b"))
    }

    @Test fun recentlyUsedDetailsSurviveEviction() {
        val cache = RecentCache<Int>(2)
        cache["a"] = 1
        cache["b"] = 2
        assertEquals(1, cache["a"])
        cache["c"] = 3
        assertNull(cache["b"])
        assertEquals(listOf(1, 3), cache.snapshot())
    }

    @Test fun guestSearchNormalizesAndDeduplicates() {
        val index = GuestCatalog()
        index.add(movie)
        index.add(movie)
        assertEquals(movie, index.search("ЛЕД 2").single())
        assertEquals(movie, index.search("two ice").single())
        assertTrue(index.search("!!!").isEmpty())
    }

    @Test fun oldRangeCannotReplaceLatestSeek() {
        val requests = com.dlna.rucinema.torrent.ReaderOrder()
        val previous = requests.open()
        val current = requests.open()
        assertFalse(requests.current(previous))
        assertTrue(requests.current(current))
    }

    @Test fun pieceReservationsCountSparseSeeksOnlyOnce() {
        val budget = PieceBudget(25, 10)
        assertTrue(budget.reserve(10000))
        assertTrue(budget.reserve(0))
        assertFalse(budget.reserve(1))
        assertTrue(budget.reserve(10000))
        assertFalse(PieceBudget(-10, 10).reserve(0))
    }
}
