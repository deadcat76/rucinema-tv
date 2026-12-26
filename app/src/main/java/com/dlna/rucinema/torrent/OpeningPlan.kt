package com.dlna.rucinema.torrent

internal data class OpeningPlan(val pieces: Int, val bytes: Long) {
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
