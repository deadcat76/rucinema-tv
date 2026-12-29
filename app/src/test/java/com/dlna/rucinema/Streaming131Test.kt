package com.dlna.rucinema

import com.dlna.rucinema.torrent.*
import java.io.IOException
import java.io.OutputStream
import java.net.SocketException
import org.junit.Assert.*
import org.junit.Test

class Streaming131Test {
    @Test fun bookmarkPrefetchUsesFileOffsetAndClampsToEpisode() {
        assertEquals(14..18, resumePieces(80 * MIB, 24 * MIB, 4 * MIB, 60_000, 120_000))
        assertEquals(6..8, resumePieces(80 * MIB, 24 * MIB, 4 * MIB, 1, 120_000))
        assertEquals(23..25, resumePieces(80 * MIB, 24 * MIB, 4 * MIB, 119_999, 120_000))
        assertTrue(resumePieces(80 * MIB, 24 * MIB, 4 * MIB, 100, 0).isEmpty())
    }

    @Test fun largeMovieEstimateDoesNotOverflowLong() {
        val parts = resumePieces(80L * 1024 * MIB, 0L, 8 * MIB, 90_000_000L, 100_000_000L)
        assertEquals(9215..9217, parts)
    }

    @Test fun linearPlaybackRequiresFreshBudgetAtRotation() {
        val budget = PieceBudget(768 * MIB, 8 * MIB)
        var anchor = 0
        while (anchor < 1000 && budget.reserve(anchor)) {
            PieceWindow.plan(anchor, 999, 8 * MIB, budget)
            anchor++
        }
        assertEquals(95, anchor)
        val next = PieceWindow.plan(anchor, 999, 8 * MIB, PieceBudget(768 * MIB, 8 * MIB), waiting = true)
        assertEquals(95..97, next.range)
    }

    @Test fun missingNeighbourKeepsLookaheadSmallEvenWithLaterPiecesCached() {
        val piece = 8 * MIB
        val runway = PieceWindow.hasRunway(100, 500, piece) { it != 101 }
        assertFalse(runway)
        val budget = PieceBudget(512 * MIB, piece)
        val priming = PieceWindow.plan(100, 500, piece, budget, runway = runway)
        assertEquals(100..105, priming.range)
        assertTrue(PieceWindow.hasRunway(100, 500, piece) { it in 101..102 })
        assertEquals(100..140, PieceWindow.plan(100, 500, piece, budget).range)
        assertTrue(PieceWindow.hasRunway(499, 500, piece) { it == 500 })
    }

    @Test fun refillWithNoNewReaderKeepsAnchorAndCacheLimit() {
        val budget = PieceBudget(80 * MIB, 8 * MIB)
        val start = PieceWindow.plan(105, 900, 8 * MIB, budget, runway = false)
        val ready = PieceWindow.hasRunway(105, 900, 8 * MIB) { it in 106..107 }
        val refill = PieceWindow.plan(105, 900, 8 * MIB, budget, runway = ready)
        assertEquals(start.range.first, refill.range.first)
        assertEquals(113, refill.range.last)
        assertFalse(budget.reserve(114))
    }

    @Test fun startupKeepsWorkQueuedBeyondVerifiedPieces() {
        val budget = PieceBudget(512 * MIB, 4 * MIB)
        val opening = PieceWindow.plan(10, 500, 4 * MIB, budget, 14)
        assertEquals(10..14, opening.urgent)
        assertTrue(15 in opening.range)
        assertEquals(500, opening.tail)
        val expanded = PieceWindow.plan(10, 500, 4 * MIB, budget)
        assertTrue(expanded.range.last > opening.range.last)
        assertTrue(15 in expanded.urgent)
    }

    @Test fun seekDropsOldPrioritiesWithoutRefundingDisk() {
        val budget = PieceBudget(8 * MIB, MIB)
        val initial = PieceWindow.plan(0, 100, MIB, budget, 2)
        assertEquals(0..6, initial.range)
        assertFalse(budget.reserve(40))
        val back = PieceWindow.plan(3, 100, MIB, budget)
        assertEquals(3..6, back.range)
        assertEquals(100, back.tail)
    }

    @Test fun farSeekStartsAtRequestedPieceAndStopsAtEpisodeBoundary() {
        val budget = PieceBudget(1024 * MIB, 2 * MIB)
        PieceWindow.plan(50, 900, 2 * MIB, budget)
        val seek = PieceWindow.plan(897, 900, 2 * MIB, budget)
        assertEquals(897..900, seek.urgent)
        assertEquals(seek.urgent, seek.range)
    }

    @Test fun adaptiveBufferRespectsCeilingAndAlignment() {
        val size = 9L * 1024 * MIB
        val base = OpeningPlan.create(size, MIB, 4 * MIB, 20, false)
        assertEquals(base, base.adaptive(size, MIB, 4 * MIB, 20, 6 * MIB, 10))
        val slow = base.adaptive(size, MIB, 4 * MIB, 20, MIB, 1)
        assertEquals(OpeningPlan(6, 23 * MIB), slow)
        assertEquals(slow, base.adaptive(size, MIB, 4 * MIB, 20, 6 * MIB, 1))
    }

    @Test fun unbufferedSeekReservesOnlyImmediateNeighboursUntilReady() {
        val budget = PieceBudget(512 * MIB, 8 * MIB)
        val blocked = PieceWindow.plan(105, 900, 8 * MIB, budget, waiting = true)
        assertEquals(105..105, blocked.urgent)
        assertEquals(105..107, blocked.range)
        val ready = PieceWindow.plan(105, 900, 8 * MIB, budget)
        assertTrue(ready.range.last > blocked.range.last)
        assertEquals(900, ready.tail)
    }

    @Test fun retryRequiresContinuousWaitForSamePiece() {
        val retry = PieceRetry()
        assertFalse(retry.due(3, 0))
        assertFalse(retry.due(3, 5999))
        assertTrue(retry.due(3, 6000))
        assertFalse(retry.due(3, 6001))
        assertFalse(retry.due(4, 12000))
        assertFalse(retry.due(-1, 18000))
        assertFalse(retry.due(4, 19000))
    }

    @Test fun cancelledRangeClosesReaderOnlyOnce() {
        var closed = 0
        val output = RangeOutput(object : OutputStream() {
            override fun write(b: Int) { throw SocketException("Broken pipe") }
        }) { closed++ }
        output.write(byteArrayOf(1))
        output.write(2)
        output.flush()
        assertEquals(1, closed)
    }

    @Test fun otherIoErrorsRemainVisible() {
        val output = RangeOutput(object : OutputStream() {
            override fun write(b: Int) { throw IOException("I/O") }
        }) { fail() }
        assertThrows(IOException::class.java) { output.write(1) }
    }

    @Test fun seekCancelsOldWaitBeforeNewHttpConnectionArrives() {
        val readers = ReaderOrder()
        val previous = readers.open()
        readers.supersede()
        assertFalse(readers.current(previous))
        val next = readers.open()
        assertTrue(readers.current(next))
        assertFalse(readers.current(previous))
    }

    @Test fun supersededHttpReadStopsWaitingAndNeverReprioritizes() {
        var calls = 0
        val bridge = object : PieceAvailabilityBridge {
            override val sessionId = "test"
            override val fileLength = MIB
            override val fileName = "test.mkv"
            override val fileTorrentOffset = 0L
            override val pieceLength = MIB
            override val targetFile get() = error("No disk reads expected")
            override val readers = ReaderOrder()
            override fun hasPiece(pieceIndex: Int) = false
            override fun flushDiskCache() = Unit
            override fun onReadRequest(fileByteOffset: Long, reader: Long): Boolean {
                calls++
                readers.open()
                return true
            }
        }
        TorrentPieceInputStream(bridge, 0, MIB - 1).use { assertEquals(-1, it.read()) }
        assertEquals(1, calls)
    }
}
