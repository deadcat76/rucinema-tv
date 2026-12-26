package com.dlna.rucinema.torrent

import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URLEncoder

internal interface PieceAvailabilityBridge {
    val sessionId: String
    val targetFile: File
    val fileLength: Long
    val fileTorrentOffset: Long
    val pieceLength: Long
    val fileName: String

    fun hasPiece(pieceIndex: Int): Boolean
    val readers: ReaderOrder
    fun onReadRequest(fileByteOffset: Long, reader: Long): Boolean
    fun flushDiskCache()
}

internal class LocalTorrentHttpServer : NanoHTTPD("127.0.0.1", 0) {

    @Volatile
    private var activeBridge: PieceAvailabilityBridge? = null

    fun ensureStarted() {
        if (!isAlive) {
            start(SOCKET_READ_TIMEOUT, true)
        }
    }

    fun registerStream(bridge: PieceAvailabilityBridge): String {
        ensureStarted()
        activeBridge = bridge
        val safeName = URLEncoder.encode(bridge.fileName, "UTF-8").replace("+", "%20")
        return "http://127.0.0.1:$listeningPort/stream/${bridge.sessionId}/$safeName"
    }

    fun clearStream() {
        activeBridge = null
    }

    override fun serve(session: IHTTPSession): Response {
        val bridge = activeBridge
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No active stream")

        if (!session.uri.startsWith("/stream/${bridge.sessionId}")) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Session expired")
        }

        val mimeType = EpisodeNameParser.guessMimeType(bridge.fileName)
        val totalLen = bridge.fileLength

        if (session.method == Method.HEAD) {
            return newFixedLengthResponse(Response.Status.OK, mimeType, "").apply {
                addHeader("Accept-Ranges", "bytes")
                addHeader("Content-Length", totalLen.toString())
                addHeader("Connection", "close")
            }
        }

        val rangeHeader = session.headers["range"] ?: session.headers["Range"]
        val byteRange = HttpRangeParser.parse(rangeHeader, totalLen)


        val stream = TorrentPieceInputStream(
            bridge = bridge,
            startOffset = byteRange.start,
            endInclusive = byteRange.endInclusive
        )

        val status = if (byteRange.isPartial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        return newFixedLengthResponse(status, mimeType, stream, byteRange.contentLength).apply {
            addHeader("Accept-Ranges", "bytes")
            if (byteRange.isPartial) {
                addHeader(
                    "Content-Range",
                    "bytes ${byteRange.start}-${byteRange.endInclusive}/${byteRange.totalLength}"
                )
            }
            addHeader("Cache-Control", "no-store")
        }
    }
}

private class TorrentPieceInputStream(
    private val bridge: PieceAvailabilityBridge,
    startOffset: Long,
    private val endInclusive: Long
) : InputStream() {

    private val reader = bridge.readers.open()
    private var currentOffset: Long = startOffset

    @Volatile
    private var closed: Boolean = false
    private var raf: RandomAccessFile? = null
    private var openedFile: File? = null
    private var lastPrioritizedPiece: Int = -1

    override fun read(): Int {
        val single = ByteArray(1)
        val n = read(single, 0, 1)
        return if (n <= 0) -1 else (single[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (closed) return -1
        if (len == 0) return 0
        if (currentOffset > endInclusive) return -1

        val globalBytePos = bridge.fileTorrentOffset + currentOffset
        val pieceLength = bridge.pieceLength.coerceAtLeast(16384L)
        val targetPiece = (globalBytePos / pieceLength).toInt()

        if (targetPiece != lastPrioritizedPiece) {
            lastPrioritizedPiece = targetPiece
            if (!bridge.onReadRequest(currentOffset, reader)) return -1
        }

        // Wait until libtorrent downloads and hash-verifies targetPiece
        var waitedMs = 0L
        while (!closed && !bridge.hasPiece(targetPiece)) {
            // Release the old inode before a cache generation is replaced.
            raf?.close()
            raf = null
            if (waitedMs % 1500L == 0L) {
                if (!bridge.onReadRequest(currentOffset, reader)) return -1
            }
            try {
                Thread.sleep(60)
            } catch (_: InterruptedException) {
                closed = true
                return -1
            }
            waitedMs += 60L
            if (waitedMs > 90_000L) {
                throw IOException("Таймаут ожидания куска торрента #$targetPiece")
            }
        }
        if (closed) return -1

        val pieceEndGlobalExclusive = (targetPiece.toLong() + 1L) * pieceLength
        val bytesLeftInPiece = (pieceEndGlobalExclusive - globalBytePos).coerceAtLeast(1L)
        val bytesLeftInRange = (endInclusive - currentOffset + 1L).coerceAtLeast(1L)
        val toRead = minOf(len.toLong(), bytesLeftInPiece, bytesLeftInRange).toInt()

        val randomAccess = ensureRandomAccessFile(currentOffset + toRead)
            ?: throw IOException("Файл кэша ещё не создан на диске")

        randomAccess.seek(currentOffset)
        val bytesRead = randomAccess.read(b, off, toRead)
        if (bytesRead <= 0) {
            bridge.flushDiskCache()
            Thread.sleep(50)
            randomAccess.seek(currentOffset)
            val retryRead = randomAccess.read(b, off, toRead)
            if (retryRead <= 0) return -1
            currentOffset += retryRead
            return retryRead
        }

        currentOffset += bytesRead
        return bytesRead
    }

    private fun ensureRandomAccessFile(requiredLength: Long): RandomAccessFile? {
        val file = bridge.targetFile
        if (!file.exists() || file.length() < requiredLength) {
            bridge.flushDiskCache()
            var retries = 0
            while ((!file.exists() || file.length() < requiredLength) && !closed && retries < 100) {
                if (retries > 0 && retries % 10 == 0) {
                    bridge.flushDiskCache()
                }
                Thread.sleep(50)
                retries++
            }
        }
        if (!file.exists()) return null
        if (raf == null || openedFile != file) {
            raf?.close()
            raf = RandomAccessFile(file, "r")
            openedFile = file
        }
        return raf
    }

    override fun close() {
        closed = true
        runCatching { raf?.close() }
        raf = null
    }
}
