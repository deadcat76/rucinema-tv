package com.dlna.rucinema.torrent

import com.dlna.rucinema.data.model.TorrentVideoFile
import java.util.Locale

data class LiveStreamStats(
    val downloadSpeedBytes: Long = 0L,
    val uploadSpeedBytes: Long = 0L,
    val peers: Int = 0,
    val seeds: Int = 0,
    val bufferedBytes: Long = 0L,
    val targetBufferBytes: Long = 20L * 1024L * 1024L,
    val fileDownloadedBytes: Long = 0L,
    val fileTotalBytes: Long = 0L,
    val engineName: String = "Встроенный",
    val stalledNoPeersSeconds: Int = 0
) {
    val speedFormatted: String
        get() {
            val mbps = downloadSpeedBytes / (1024.0 * 1024.0)
            val kbps = downloadSpeedBytes / 1024.0
            return if (mbps >= 1.0) String.format(Locale.getDefault(), "%.1f МБ/с", mbps) else String.format(Locale.getDefault(), "%.0f КБ/с", kbps)
        }

    val bufferPercent: Int
        get() {
            if (targetBufferBytes <= 0L) return 100
            return ((bufferedBytes * 100L) / targetBufferBytes).toInt().coerceIn(0, 100)
        }
}

sealed class TorrentSessionState {
    data object Idle : TorrentSessionState()
    data class ResolvingMetadata(val title: String, val sourceLabel: String) : TorrentSessionState()
    data class AwaitingFileSelection(
        val title: String,
        val files: List<TorrentVideoFile>
    ) : TorrentSessionState()
    data class Buffering(
        val title: String,
        val file: TorrentVideoFile,
        val streamUrl: String,
        val stats: LiveStreamStats
    ) : TorrentSessionState()
    data class Ready(
        val title: String,
        val file: TorrentVideoFile,
        val allFiles: List<TorrentVideoFile>,
        val streamUrl: String,
        val stats: LiveStreamStats
    ) : TorrentSessionState()
    data class Error(val message: String) : TorrentSessionState()
}

data class HttpByteRange(
    val start: Long,
    val endInclusive: Long,
    val totalLength: Long,
    val isPartial: Boolean
) {
    val contentLength: Long
        get() = (endInclusive - start + 1L).coerceAtLeast(0L)
}

object HttpRangeParser {
    /**
     * Parses RFC 7233 HTTP Range header (e.g. "bytes=0-", "bytes=1048576-2097151", "bytes=-65536").
     */
    fun parse(rangeHeader: String?, fileLength: Long): HttpByteRange {
        if (fileLength <= 0L) {
            return HttpByteRange(0L, 0L, 0L, isPartial = false)
        }
        val header = rangeHeader?.trim().orEmpty()
        if (!header.startsWith("bytes=", ignoreCase = true)) {
            return HttpByteRange(0L, fileLength - 1L, fileLength, isPartial = false)
        }

        val spec = header.substringAfter('=').substringBefore(',').trim()
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0) {
            return HttpByteRange(0L, fileLength - 1L, fileLength, isPartial = false)
        }

        val left = spec.substring(0, dashIdx).trim()
        val right = spec.substring(dashIdx + 1).trim()

        if (left.isEmpty()) {
            // Suffix range: bytes=-65536
            val suffixLen = right.toLongOrNull()?.coerceAtLeast(1L) ?: return HttpByteRange(
                0L,
                fileLength - 1L,
                fileLength,
                isPartial = false
            )
            val start = (fileLength - suffixLen).coerceAtLeast(0L)
            return HttpByteRange(start, fileLength - 1L, fileLength, isPartial = true)
        }

        val start = left.toLongOrNull()?.coerceIn(0L, fileLength - 1L) ?: 0L
        val end = right.toLongOrNull()?.coerceIn(start, fileLength - 1L) ?: (fileLength - 1L)
        return HttpByteRange(start = start, endInclusive = end, totalLength = fileLength, isPartial = true)
    }
}

object EpisodeNameParser {

    private val videoExtensions = setOf(
        "mkv", "mp4", "avi", "m4v", "ts", "m2ts", "webm", "mov", "mpg", "mpeg"
    )

    data class Episode(val season: Int?, val number: Int) {
        val label get() = (season?.let { "Сезон $it • " } ?: "") + "Серия " + number.toString().padStart(2, '0')
    }

    private val paired = Regex("""(?i)(?:s(\d{1,2})[. _-]*e|(?<!\d)(\d{1,2})[xх])(\d{1,3})(?!\d)""")
    private val season = Regex("""(?i)(?:^|[^\p{L}\d])(?:сезон|season|s)[. _-]*(\d{1,2})(?!\d)|(?<!\d)(\d{1,2})[. _-]*сезон""")
    private val episode = Regex("""(?i)(?:^|[^\p{L}\d])(?:серия|episode|ep|e|выпуск|часть)[. _-]*(\d{1,3})(?!\d)|(?<!\d)(\d{1,3})[. _-]*серия""")
    private val leading = Regex("""^(\d{1,3})(?:[. _-]|$)""")

    fun parseEpisode(path: String): Episode? {
        val normalized = path.lowercase().replace('\\', '/')
        val name = normalized.substringAfterLast('/')
        paired.find(name)?.let {
            return Episode((it.groups[1] ?: it.groups[2])!!.value.toInt(), it.groupValues[3].toInt())
        }
        fun MatchResult.number() = (groups[1] ?: groups[2])!!.value.toInt()
        val seasonNo = normalized.split('/').asReversed().firstNotNullOfOrNull { season.find(it)?.number() }
        val number = episode.find(name)?.number()
            ?: (if (seasonNo != null) leading.find(name)?.groupValues?.get(1)?.toInt() else null)
            ?: return null
        return Episode(seasonNo, number)
    }

    fun isVideoFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in videoExtensions
    }

    fun guessMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mkv" -> "video/x-matroska"
            "mp4", "m4v" -> "video/mp4"
            "avi" -> "video/x-msvideo"
            "webm" -> "video/webm"
            "ts", "m2ts" -> "video/mp2t"
            "mov" -> "video/quicktime"
            else -> "video/*"
        }
    }

    fun extractEpisodeLabel(pathOrName: String): String? = parseEpisode(pathOrName)?.label

    /**
     * Filters non-sample video files and sorts episodes in natural numeric order (1, 2, ..., 10).
     */
    fun filterAndSortVideoFiles(rawFiles: List<TorrentVideoFile>): List<TorrentVideoFile> {
        val videos = rawFiles.filter { isVideoFile(it.name) }
        if (videos.isEmpty()) return rawFiles.sortedByDescending { it.sizeBytes }

        val maxSize = videos.maxOf { it.sizeBytes }
        // Exclude tiny "sample.mkv" clips if full movie/episode files (> 40 MB) exist
        val withoutSamples = if (maxSize > 60L * 1024L * 1024L) {
            videos.filter { f ->
                !(f.name.contains("sample", ignoreCase = true) && f.sizeBytes < 45L * 1024L * 1024L)
            }.ifEmpty { videos }
        } else {
            videos
        }

        val episodes = withoutSamples.associate { it.index to parseEpisode(it.relativePath) }
        return withoutSamples.sortedWith(
            compareBy<TorrentVideoFile> { episodes[it.index]?.season ?: Int.MAX_VALUE }
                .thenBy { episodes[it.index]?.number ?: Int.MAX_VALUE }
                .thenComparator { a, b -> naturalCompare(a.relativePath, b.relativePath) }
        )
    }

    fun naturalCompare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                var numA = 0L
                while (ia < a.length && a[ia].isDigit()) {
                    numA = (numA * 10L + (a[ia] - '0')).coerceAtMost(Long.MAX_VALUE / 20)
                    ia++
                }
                var numB = 0L
                while (ib < b.length && b[ib].isDigit()) {
                    numB = (numB * 10L + (b[ib] - '0')).coerceAtMost(Long.MAX_VALUE / 20)
                    ib++
                }
                if (numA != numB) return numA.compareTo(numB)
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return a.length.compareTo(b.length)
    }
}
