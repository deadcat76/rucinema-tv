package com.dlna.rucinema.data.model

import java.util.Locale

enum class ProxyType(val label: String) {
    NONE("Прямое подключение (или VPN на роутере/приставке)"),
    SOCKS5("SOCKS5 прокси"),
    HTTP("HTTP прокси")
}

enum class StreamEngineMode(val label: String) {
    BUILT_IN("Встроенный движок (libtorrent4j + автоочистка кэша)"),
    TORRSERVER("Внешний / локальный TorrServer (стриминг в ОЗУ)")
}

enum class PlayerPreference(val label: String) {
    BUILT_IN("Встроенный ТВ-плеер (ExoPlayer)"),
    EXTERNAL("Внешний плеер (Vimu, VLC, MX, Just Player)")
}

enum class ContentType(val label: String) {
    MOVIES("Фильмы"),
    SERIES("Сериалы"),
    ANIMATION("Мультфильмы и Аниме"),
    DOCS("Документальное и ТВ")
}

data class AppSettings(
    val baseUrl: String = "https://rutracker.org",
    val proxyType: ProxyType = ProxyType.NONE,
    val proxyHost: String = "",
    val proxyPort: Int = 1080,
    val proxyUser: String = "",
    val proxyPassword: String = "",
    val rutrackerUsername: String = "",
    val rutrackerSessionCookie: String = "",
    val streamEngineMode: StreamEngineMode = StreamEngineMode.BUILT_IN,
    val torrServerUrl: String = "http://127.0.0.1:8090",
    val torrServerUsername: String = "",
    val torrServerPassword: String = "",
    // Safe default for Xiaomi Mi Box S 2nd Gen (8 GB internal flash)
    val maxCacheSizeMb: Int = 1536,
    val deleteCacheOnExit: Boolean = true,
    val prebufferMb: Int = 20,
    val preferDirectTorrentInterface: Boolean = true,
    val playerPreference: PlayerPreference = PlayerPreference.BUILT_IN
) {
    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/').let { url ->
            when {
                url.isBlank() -> "https://rutracker.org"
                url.endsWith("/forum", ignoreCase = true) -> url.dropLast(6)
                url.contains("/forum/index.php", ignoreCase = true) ->
                    url.substringBefore("/forum", "https://rutracker.org")
                else -> url
            }
        }

    val forumBaseUrl: String
        get() = "$normalizedBaseUrl/forum"
}

data class ForumSection(
    val forumId: String,
    val title: String,
    val categoryTitle: String = "",
    val isSubforum: Boolean = false
)

data class ForumCategory(
    val id: String,
    val title: String,
    val sections: List<ForumSection>
)

data class CinemaCollection(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String,
    val contentType: ContentType,
    val forumIds: List<String>
)

data class ReleaseItem(
    val topicId: String,
    val rawTitle: String,
    val cleanTitle: String,
    val originalTitle: String? = null,
    val year: String? = null,
    val countries: String? = null,
    val genres: String? = null,
    val director: String? = null,
    val qualityBadge: String = "HD",
    val audioBadge: String? = null,
    val seasonEpisodeInfo: String? = null,
    val sizeText: String = "",
    val sizeBytesApprox: Long = 0L,
    val seeders: Int = 0,
    val leechers: Int = 0,
    val forumId: String? = null,
    val forumTitle: String? = null,
    val posterUrl: String? = null,
    val magnetUri: String? = null,
    val ratingKp: String? = null,
    val ratingImdb: String? = null,
    val isSeries: Boolean = false
)

data class TopicDetails(
    val release: ReleaseItem,
    val posterUrl: String? = null,
    val screenshots: List<String> = emptyList(),
    val description: String = "",
    val specs: List<Pair<String, String>> = emptyList(),
    val magnetUri: String? = null,
    val torrentDownloadUrl: String? = null,
    val infoHash: String? = null
)

data class TorrentVideoFile(
    val index: Int,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val episodeLabel: String? = null
) {
    val formattedSize: String
        get() {
            val gb = sizeBytes / (1024.0 * 1024.0 * 1024.0)
            val mb = sizeBytes / (1024.0 * 1024.0)
            return if (gb >= 1.0) String.format(Locale.getDefault(), "%.2f ГБ", gb) else String.format(Locale.getDefault(), "%.0f МБ", mb)
        }
}

data class WatchHistoryItem(
    val release: ReleaseItem,
    val lastFileIndex: Int = 0,
    val lastFileName: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
    val nextFileIndex: Int? = null,
    val nextFileName: String = ""
)

data class ForumPageResult(
    val topics: List<ReleaseItem>,
    val childForums: List<ForumSection>
)

data class RuTrackerUserProfile(
    val username: String,
    val userId: String = "",
    val avatarUrl: String? = null,
    val role: String = "Пользователь",
    val tenure: String = "",
    val registeredDate: String = "",
    val messagesCount: String = "0",
    val uploaded: String = "",
    val downloadedOrRare: String = "",
    val location: String = "",
    val pmStatus: String = "Нет новых ЛС",
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

