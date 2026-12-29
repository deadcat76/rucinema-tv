package com.dlna.rucinema.torrent

import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.data.model.TorrentVideoFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class TorrServerAddResult(
    val hash: String,
    val files: List<TorrentVideoFile>
)

internal fun torrServerBaseUrl(value: String): String {
    val url = value.trim().ifBlank { "http://127.0.0.1:8090" }.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Проверьте адрес TorrServer")
    require(url.isHttps || url.host == "127.0.0.1" || url.host == "localhost") {
        "Для сетевого TorrServer требуется HTTPS. Измените адрес в настройках."
    }
    return url.toString().trimEnd('/')
}

class TorrServerClient(
    private val settingsRepository: SettingsRepository
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun baseUrl(): String =
        torrServerBaseUrl(settingsRepository.settings.value.torrServerUrl)

    private fun Request.Builder.applyAuthIfConfigured(): Request.Builder {
        val s = settingsRepository.settings.value
        if (s.torrServerUsername.isNotBlank()) {
            header("Authorization", Credentials.basic(s.torrServerUsername, s.torrServerPassword))
        }
        return this
    }

    suspend fun checkConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}/echo")
                .applyAuthIfConfigured()
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                resp.body.string().trim().ifBlank { "TorrServer доступен" }
            }
        }
    }

    suspend fun addAndResolveFiles(
        link: String,
        title: String,
        posterUrl: String?
    ): TorrServerAddResult = withContext(Dispatchers.IO) {
        val base = baseUrl()
        val addPayload = JSONObject().apply {
            put("action", "add")
            put("link", link)
            put("title", title)
            if (!posterUrl.isNullOrBlank()) put("poster", posterUrl)
            put("save_to_db", false)
        }

        val addReq = Request.Builder()
            .url("$base/torrents")
            .applyAuthIfConfigured()
            .post(addPayload.toString().toRequestBody(jsonMedia))
            .build()

        val initialJson = client.newCall(addReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("TorrServer ответил HTTP ${resp.code}. Проверьте запуск TorrServer по адресу $base")
            }
            JSONObject(resp.body.string())
        }

        val hash = initialJson.optString("hash").takeIf { it.isNotBlank() }
            ?: extractBtihFromLink(link)
            ?: throw IOException("TorrServer не вернул хэш торрента")

        var files = parseFileStats(initialJson)
        var attempts = 0
        while (files.isEmpty() && attempts < 30) {
            delay(800)
            val statJson = getTorrentJson(hash)
            if (statJson != null) {
                files = parseFileStats(statJson)
            }
            attempts++
        }

        if (files.isEmpty()) {
            throw IOException("TorrServer не смог получить список файлов раздачи (таймаут метаданных)")
        }

        TorrServerAddResult(
            hash = hash,
            files = EpisodeNameParser.filterAndSortVideoFiles(files)
        )
    }

    suspend fun getLiveStats(hash: String, targetFileSize: Long): LiveStreamStats? =
        withContext(Dispatchers.IO) {
            val json = getTorrentJson(hash) ?: return@withContext null
            val speed = json.optDouble("download_speed", 0.0).toLong()
            val upSpeed = json.optDouble("upload_speed", 0.0).toLong()
            val peers = json.optInt("active_peers", json.optInt("total_peers", 0))
            val seeds = json.optInt("connected_seeders", 0)
            val preloaded = json.optLong("preloaded_bytes", json.optLong("bytes_read", 0L))
            val preloadTarget = json.optLong("preload_size", 20L * 1024L * 1024L).coerceAtLeast(1L)

            LiveStreamStats(
                downloadSpeedBytes = speed,
                uploadSpeedBytes = upSpeed,
                peers = peers,
                seeds = seeds,
                bufferedBytes = preloaded,
                targetBufferBytes = preloadTarget,
                fileDownloadedBytes = preloaded,
                fileTotalBytes = targetFileSize,
                engineName = "TorrServer (ОЗУ)"
            )
        }

    suspend fun dropTorrent(hash: String) = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("action", "drop")
                put("hash", hash)
            }
            val req = Request.Builder()
                .url("${baseUrl()}/torrents")
                .applyAuthIfConfigured()
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().close()
        }
    }

    fun buildStreamUrl(hashOrLink: String, file: TorrentVideoFile): String {
        val safeName = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
        val encodedLink = URLEncoder.encode(hashOrLink, "UTF-8")
        return "${baseUrl()}/stream/$safeName?link=$encodedLink&index=${file.index}&play"
    }

    private fun getTorrentJson(hash: String): JSONObject? {
        return runCatching {
            val payload = JSONObject().apply {
                put("action", "get")
                put("hash", hash)
            }
            val req = Request.Builder()
                .url("${baseUrl()}/torrents")
                .applyAuthIfConfigured()
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else JSONObject(resp.body.string())
            }
        }.getOrNull()
    }

    private fun parseFileStats(json: JSONObject): List<TorrentVideoFile> {
        val arr = json.optJSONArray("file_stats") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val id = item.optInt("id", i + 1)
                val path = item.optString("path", "video_$id.mkv")
                val length = item.optLong("length", 0L)
                val name = path.substringAfterLast('/').substringAfterLast('\\')
                add(
                    TorrentVideoFile(
                        index = id,
                        name = name,
                        relativePath = path,
                        sizeBytes = length,
                        episodeLabel = EpisodeNameParser.extractEpisodeLabel(path)
                    )
                )
            }
        }
    }

    private fun extractBtihFromLink(link: String): String? {
        return Regex("""xt=urn:btih:([A-Za-z0-9]{32,40})""", RegexOption.IGNORE_CASE)
            .find(link)?.groupValues?.getOrNull(1)?.lowercase()
    }
}
