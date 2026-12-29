package com.dlna.rucinema.torrent

internal data class OpeningPlan(val pieces: Int, val bytes: Long) {
    // Estimate consumption from file size for a two-hour feature. Limit the
    // extra wait independently of the size of a single torrent piece.
    fun adaptive(size: Long, offset: Long, piece: Long, ceilingMb: Int, speed: Long, peers: Int): OpeningPlan {
        val rate = size / 7200
        if (speed >= rate * 2 && peers >= 4) return this
        val desired = minOf(size, rate * 24, ceilingMb.coerceIn(8, 64) * MIB)
        if (desired <= bytes) return this
        val skip = offset % piece
        val count = ((skip + desired + piece - 1) / piece).toInt()
        return OpeningPlan(count, minOf(size, count * piece - skip))
    }

    companion object {
        fun create(size: Long, offset: Long, piece: Long, ceilingMb: Int, resume: Boolean): OpeningPlan {
            val mb = when {
                resume -> 2
                size <= 4L * 1024 * MIB -> 6
                size <= 12L * 1024 * MIB -> 12
                else -> 20
            }.coerceAtMost(ceilingMb.coerceIn(8, 64))
            // The first piece can contain the end of another episode.
            val skip = offset % piece
            val target = minOf(size, mb * MIB)
            val count = ((skip + target + piece - 1) / piece).toInt().coerceAtLeast(1)
            return OpeningPlan(count, minOf(size, count * piece - skip))
        }
    }
}

/** The container index always wins. This estimate only overlaps startup with prefetch. */
internal fun resumePieces(
    fileSize: Long, offset: Long, length: Long, positionMs: Long, durationMs: Long
): IntRange {
    if (fileSize <= 0 || durationMs <= 0 || positionMs <= 0 || positionMs >= durationMs) return IntRange.EMPTY
    val estimated = (fileSize.toDouble() * positionMs / durationMs).toLong().coerceAtMost(fileSize - 1)
    val center = (offset + estimated) / length
    val radius = (8 * MIB / length).coerceIn(1, 24)
    val start = maxOf(offset / length, center - radius)
    val end = minOf((offset + fileSize - 1) / length, center + radius)
    return start.toInt()..end.toInt()
}
