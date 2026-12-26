package com.dlna.rucinema.torrent

import android.os.StatFs
import android.system.Os
import java.io.File

/** Sparse video files can have a logical length of tens of GB after the first seek. */
internal class StreamCache(private val root: File, private val maxMb: () -> Int) {
    fun size(dir: File = root): Long = dir.walkTopDown().filter { it.isFile }.sumOf {
        runCatching { Os.stat(it.absolutePath).st_blocks * 512L }.getOrDefault(it.length())
    }

    private fun free() = StatFs(root.absolutePath).availableBytes
    private fun limit() = maxMb().coerceAtLeast(512) * MIB

    fun remaining() = minOf(limit() - size(), free() - FREE_RESERVE)
    fun full() = free() <= FREE_RESERVE || size() >= limit()

    fun prune(required: Long, active: File?) {
        val old = root.listFiles().orEmpty().filter {
            it.isDirectory && it.name.startsWith("stream_") && it != active
        }.sortedBy { it.lastModified() }
        for (dir in old) {
            if (remaining() >= required) break
            dir.deleteRecursively()
        }
    }
}
