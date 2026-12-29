package com.dlna.rucinema.torrent

import java.util.BitSet

internal const val MIB = 1024L * 1024
internal const val FREE_RESERVE = 750 * MIB

/** Charge whole pieces when requested, even if a seek interrupts the download. */
internal class PieceBudget(bytes: Long, pieceLength: Long) {
    private val slots = (bytes.coerceAtLeast(0) / pieceLength).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    private val reserved = BitSet()
    private var count = 0

    fun reserve(piece: Int): Boolean {
        if (reserved[piece]) return true
        if (count >= slots) return false
        reserved.set(piece)
        count++
        return true
    }
}

/** A superseded Range request can finish cached reads but cannot evict a newer seek. */
internal class ReaderOrder {
    private val latest = java.util.concurrent.atomic.AtomicLong()
    fun open() = latest.incrementAndGet()
    fun current(reader: Long) = latest.get() == reader
    fun supersede() { latest.incrementAndGet() }
}

/** A single snapshot replaces the old range, including on a backward seek. */
internal data class PieceWindow(val range: IntRange, val urgent: IntRange, val tail: Int?) {
    companion object {
        fun hasRunway(anchor: Int, last: Int, length: Long, available: (Int) -> Boolean): Boolean {
            val count = ((16 * MIB + length - 1) / length).toInt().coerceIn(2, 32)
            return (anchor + 1..minOf(last, anchor + count)).all(available)
        }

        fun plan(
            anchor: Int, last: Int, length: Long, budget: PieceBudget,
            openingEnd: Int? = null, waiting: Boolean = false, runway: Boolean = true
        ): PieceWindow {
            check(budget.reserve(anchor))
            val tail = last.takeIf { it > anchor && budget.reserve(it) }
            val urgentEnd = when {
                waiting -> anchor
                openingEnd != null -> openingEnd
                else -> minOf(last, anchor + (24 * MIB / length).toInt().coerceIn(1, 48))
            }
            val ahead = when {
                waiting -> 12
                openingEnd != null -> 32
                !runway -> 40
                else -> 320
            }
            val limit = minOf(last, maxOf(urgentEnd, anchor + (ahead * MIB / length).toInt().coerceIn(2, 512)))
            var end = anchor
            while (end < limit && budget.reserve(end + 1)) end++
            return PieceWindow(anchor..end, anchor..minOf(end, urgentEnd), tail)
        }
    }
}

/** Throttle retries even when the HTTP reader polls the same missing block. */
internal class PieceRetry {
    private var waitingFor = -1
    private var since = 0L
    fun due(piece: Int, now: Long): Boolean {
        if (waitingFor != piece) {
            waitingFor = piece
            since = now
        }
        if (piece < 0 || now - since < 6000L) return false
        since = now
        return true
    }
}
