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
}
