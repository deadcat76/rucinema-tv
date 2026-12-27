package com.dlna.rucinema.data

import android.content.Context
import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.PlayerPreference
import com.dlna.rucinema.data.model.ProxyType
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.data.model.StreamEngineMode
import com.dlna.rucinema.data.model.WatchHistoryItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class SettingsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("rucinema_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _favorites = MutableStateFlow(loadFavorites())
    val favorites: StateFlow<List<ReleaseItem>> = _favorites.asStateFlow()

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<WatchHistoryItem>> = _history.asStateFlow()

    private val _userProfile = MutableStateFlow(loadUserProfile())
    val userProfile: StateFlow<RuTrackerUserProfile?> = _userProfile.asStateFlow()

    // Index and explicit profile refreshes may both finish after a logout.
    @Volatile internal var profileRevision = 0L
        private set

    @Synchronized
    internal fun commitProfile(revision: Long, profile: RuTrackerUserProfile): Boolean {
        if (revision != profileRevision) return false
        updateSettings { it.copy(rutrackerUsername = profile.username) }
        saveUserProfile(profile)
        return true
    }

    @Synchronized
    internal fun clearAccount(clearSavedUsername: Boolean) {
        profileRevision++
        if (clearSavedUsername) saveUserProfile(null)
        updateSettings {
            it.copy(rutrackerSessionCookie = "", rutrackerUsername = if (clearSavedUsername) "" else it.rutrackerUsername)
        }
    }

    private fun saveUserProfile(profile: RuTrackerUserProfile?) {
        if (profile == null) {
            prefs.edit().remove("user_profile_json").apply()
        } else {
            val obj = JSONObject().apply {
                put("username", profile.username)
                put("userId", profile.userId)
                put("avatarUrl", profile.avatarUrl ?: "")
                put("role", profile.role)
                put("tenure", profile.tenure)
                put("registeredDate", profile.registeredDate)
                put("messagesCount", profile.messagesCount)
                put("uploaded", profile.uploaded)
                put("downloadedOrRare", profile.downloadedOrRare)
                put("location", profile.location)
                put("pmStatus", profile.pmStatus)
                put("updatedAtEpochMs", profile.updatedAtEpochMs)
            }
            prefs.edit().putString("user_profile_json", obj.toString()).apply()
        }
        _userProfile.value = profile
    }

    private fun loadUserProfile(): RuTrackerUserProfile? {
        val raw = prefs.getString("user_profile_json", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            val uname = o.optString("username")
            if (uname.isBlank()) return@runCatching null
            RuTrackerUserProfile(
                username = uname,
                userId = o.optString("userId", ""),
                avatarUrl = o.optString("avatarUrl").takeIf { it.isNotBlank() },
                role = o.optString("role", "Пользователь"),
                tenure = o.optString("tenure", ""),
                registeredDate = o.optString("registeredDate", ""),
                messagesCount = o.optString("messagesCount", "0"),
                uploaded = o.optString("uploaded", ""),
                downloadedOrRare = o.optString("downloadedOrRare", ""),
                location = o.optString("location", ""),
                pmStatus = o.optString("pmStatus", "Нет новых ЛС"),
                updatedAtEpochMs = o.optLong("updatedAtEpochMs", 0L)
            )
        }.getOrNull()
    }

    @Synchronized
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val previous = _settings.value
        val updated = transform(previous)
        if (previous.rutrackerSessionCookie != updated.rutrackerSessionCookie ||
            previous.rutrackerUsername != updated.rutrackerUsername ||
            previous.forumBaseUrl != updated.forumBaseUrl
        ) profileRevision++
        saveSettings(updated)
        _settings.value = updated
    }

    fun toggleFavorite(item: ReleaseItem) {
        val current = _favorites.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.topicId == item.topicId }
        if (existingIdx >= 0) {
            current.removeAt(existingIdx)
        } else {
            current.add(0, item)
        }
        saveFavorites(current)
        _favorites.value = current
    }

    fun updateFavoriteMetadata(item: ReleaseItem) {
        val current = _favorites.value.toMutableList()
        val idx = current.indexOfFirst { it.topicId == item.topicId }
        if (idx >= 0) {
            current[idx] = item
            saveFavorites(current)
            _favorites.value = current
        }
    }

    fun recordWatchProgress(
        release: ReleaseItem,
        fileIndex: Int,
        fileName: String,
        positionMs: Long,
        durationMs: Long,
        next: com.dlna.rucinema.data.model.TorrentVideoFile? = null
    ) {
        val trimmed = _history.value.record(
            WatchHistoryItem(
                release = release,
                lastFileIndex = fileIndex,
                lastFileName = fileName,
                positionMs = positionMs,
                durationMs = durationMs,
                nextFileIndex = next?.index,
                nextFileName = next?.let { it.episodeLabel ?: it.name }.orEmpty(),
                updatedAtEpochMs = System.currentTimeMillis()
            )
        )
        saveHistory(trimmed)
        _history.value = trimmed
    }

    private fun loadSettings(): AppSettings {
        return AppSettings(
            baseUrl = prefs.getString("base_url", "https://rutracker.org") ?: "https://rutracker.org",
            proxyType = runCatching {
                ProxyType.valueOf(prefs.getString("proxy_type", ProxyType.NONE.name)!!)
            }.getOrDefault(ProxyType.NONE),
            proxyHost = prefs.getString("proxy_host", "") ?: "",
            proxyPort = prefs.getInt("proxy_port", 1080),
            proxyUser = prefs.getString("proxy_user", "") ?: "",
            proxyPassword = prefs.getString("proxy_password", "") ?: "",
            rutrackerUsername = prefs.getString("rt_username", "") ?: "",
            rutrackerSessionCookie = prefs.getString("rt_session_cookie", "") ?: "",
            streamEngineMode = runCatching {
                StreamEngineMode.valueOf(prefs.getString("stream_mode", StreamEngineMode.BUILT_IN.name)!!)
            }.getOrDefault(StreamEngineMode.BUILT_IN),
            torrServerUrl = prefs.getString("torrserver_url", "http://127.0.0.1:8090") ?: "http://127.0.0.1:8090",
            torrServerUsername = prefs.getString("torrserver_user", "") ?: "",
            torrServerPassword = prefs.getString("torrserver_pass", "") ?: "",
            maxCacheSizeMb = prefs.getInt("max_cache_mb", 1536),
            deleteCacheOnExit = prefs.getBoolean("delete_cache_on_exit", true),
            prebufferMb = prefs.getInt("prebuffer_mb", 20),
            preferDirectTorrentInterface = prefs.getBoolean("prefer_direct_torrent_iface", true),
            playerPreference = runCatching {
                PlayerPreference.valueOf(prefs.getString("player_pref", PlayerPreference.BUILT_IN.name)!!)
            }.getOrDefault(PlayerPreference.BUILT_IN)
        )
    }

    private fun saveSettings(s: AppSettings) {
        prefs.edit()
            .putString("base_url", s.baseUrl)
            .putString("proxy_type", s.proxyType.name)
            .putString("proxy_host", s.proxyHost)
            .putInt("proxy_port", s.proxyPort)
            .putString("proxy_user", s.proxyUser)
            .putString("proxy_password", s.proxyPassword)
            .putString("rt_username", s.rutrackerUsername)
            .putString("rt_session_cookie", s.rutrackerSessionCookie)
            .putString("stream_mode", s.streamEngineMode.name)
            .putString("torrserver_url", s.torrServerUrl)
            .putString("torrserver_user", s.torrServerUsername)
            .putString("torrserver_pass", s.torrServerPassword)
            .putInt("max_cache_mb", s.maxCacheSizeMb)
            .putBoolean("delete_cache_on_exit", s.deleteCacheOnExit)
            .putInt("prebuffer_mb", s.prebufferMb)
            .putBoolean("prefer_direct_torrent_iface", s.preferDirectTorrentInterface)
            .putString("player_pref", s.playerPreference.name)
            .apply()
    }

    private fun loadFavorites(): List<ReleaseItem> {
        val raw = prefs.getString("favorites_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(releaseFromJson(arr.getJSONObject(i)))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveFavorites(items: List<ReleaseItem>) {
        val arr = JSONArray()
        items.take(100).forEach { arr.put(releaseToJson(it)) }
        prefs.edit().putString("favorites_json", arr.toString()).apply()
    }

    private fun loadHistory(): List<WatchHistoryItem> {
        val raw = prefs.getString("history_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        WatchHistoryItem(
                            release = releaseFromJson(obj.getJSONObject("release")),
                            lastFileIndex = obj.optInt("lastFileIndex", 0),
                            lastFileName = obj.optString("lastFileName", ""),
                            positionMs = obj.optLong("positionMs", 0L),
                            durationMs = obj.optLong("durationMs", 0L),
                            updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
                            nextFileIndex = obj.optInt("nextFileIndex", -1).takeIf { it >= 0 },
                            nextFileName = obj.optString("nextFileName")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveHistory(items: List<WatchHistoryItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("release", releaseToJson(item.release))
                    put("lastFileIndex", item.lastFileIndex)
                    put("lastFileName", item.lastFileName)
                    put("positionMs", item.positionMs)
                    put("durationMs", item.durationMs)
                    put("updatedAtEpochMs", item.updatedAtEpochMs)
                    put("nextFileIndex", item.nextFileIndex)
                    put("nextFileName", item.nextFileName)
                }
            )
        }
        prefs.edit().putString("history_json", arr.toString()).apply()
    }

    companion object {
        fun releaseToJson(r: ReleaseItem): JSONObject = JSONObject().apply {
            put("topicId", r.topicId)
            put("rawTitle", r.rawTitle)
            put("cleanTitle", r.cleanTitle)
            put("originalTitle", r.originalTitle ?: "")
            put("year", r.year ?: "")
            put("countries", r.countries ?: "")
            put("genres", r.genres ?: "")
            put("director", r.director ?: "")
            put("qualityBadge", r.qualityBadge)
            put("audioBadge", r.audioBadge ?: "")
            put("seasonEpisodeInfo", r.seasonEpisodeInfo ?: "")
            put("sizeText", r.sizeText)
            put("sizeBytesApprox", r.sizeBytesApprox)
            put("seeders", r.seeders)
            put("leechers", r.leechers)
            put("forumId", r.forumId ?: "")
            put("forumTitle", r.forumTitle ?: "")
            put("posterUrl", r.posterUrl ?: "")
            put("magnetUri", r.magnetUri ?: "")
            put("ratingKp", r.ratingKp ?: "")
            put("ratingImdb", r.ratingImdb ?: "")
            put("isSeries", r.isSeries)
        }

        fun releaseFromJson(o: JSONObject): ReleaseItem = ReleaseItem(
            topicId = o.getString("topicId"),
            rawTitle = o.optString("rawTitle", ""),
            cleanTitle = o.optString("cleanTitle", ""),
            originalTitle = o.optString("originalTitle").takeIf { it.isNotBlank() },
            year = o.optString("year").takeIf { it.isNotBlank() },
            countries = o.optString("countries").takeIf { it.isNotBlank() },
            genres = o.optString("genres").takeIf { it.isNotBlank() },
            director = o.optString("director").takeIf { it.isNotBlank() },
            qualityBadge = o.optString("qualityBadge", "HD"),
            audioBadge = o.optString("audioBadge").takeIf { it.isNotBlank() },
            seasonEpisodeInfo = o.optString("seasonEpisodeInfo").takeIf { it.isNotBlank() },
            sizeText = o.optString("sizeText", ""),
            sizeBytesApprox = o.optLong("sizeBytesApprox", 0L),
            seeders = o.optInt("seeders", 0),
            leechers = o.optInt("leechers", 0),
            forumId = o.optString("forumId").takeIf { it.isNotBlank() },
            forumTitle = o.optString("forumTitle").takeIf { it.isNotBlank() },
            posterUrl = o.optString("posterUrl").takeIf { it.isNotBlank() },
            magnetUri = o.optString("magnetUri").takeIf { it.isNotBlank() },
            ratingKp = o.optString("ratingKp").takeIf { it.isNotBlank() },
            ratingImdb = o.optString("ratingImdb").takeIf { it.isNotBlank() },
            isSeries = o.optBoolean("isSeries", false)
        )
    }
}
