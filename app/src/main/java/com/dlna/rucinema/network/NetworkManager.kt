package com.dlna.rucinema.network

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.ProxyType
import com.dlna.rucinema.data.parser.RuTrackerHtmlParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

sealed class LoginResult {
    data class Success(val username: String) : LoginResult()
    data object CaptchaRequired : LoginResult()
    data object CloudflareBlocked : LoginResult()
    data class Error(val message: String) : LoginResult()
}

class NetworkManager(
    context: Context,
    private val settingsRepository: SettingsRepository
) {
    private val appContext = context.applicationContext
    private val cookiePrefs = context.getSharedPreferences("rutracker_cookies", Context.MODE_PRIVATE)
    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
    private val win1251: Charset = Charset.forName("windows-1251")
    private val effectiveUserAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(appContext) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: USER_AGENT
    }

    @Volatile
    private var cachedSettingsSnapshot: AppSettings? = null

    @Volatile
    private var cachedClient: OkHttpClient? = null

    init {
        loadPersistedCookies()
        syncSessionFromWebView()
    }

    private val cookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val hostKey = rootDomain(url.host)
            val list = cookieStore.getOrPut(hostKey) { mutableListOf() }
            synchronized(list) {
                for (incoming in cookies) {
                    list.removeAll { it.name == incoming.name }
                    if (incoming.expiresAt > System.currentTimeMillis()) {
                        list.add(incoming)
                    }
                }
                persistCookies()
            }
            // Mirror bb_session into AppSettings if present so user sees logged-in state
            cookies.firstOrNull { it.name == "bb_session" && it.value != "deleted" }?.let { session ->
                if (settingsRepository.settings.value.rutrackerSessionCookie != session.value) {
                    settingsRepository.updateSettings { it.copy(rutrackerSessionCookie = session.value) }
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val result = mutableListOf<Cookie>()
            val hostKey = rootDomain(url.host)
            cookieStore[hostKey]?.let { stored ->
                synchronized(stored) {
                    val now = System.currentTimeMillis()
                    result.addAll(stored.filter { it.expiresAt > now })
                }
            }
            // Also merge cookies from Android's system WebView CookieManager (e.g. user login or browser check)
            runCatching {
                val webViewCookies = CookieManager.getInstance().getCookie(url.toString())
                if (!webViewCookies.isNullOrBlank()) {
                    for (pair in webViewCookies.split(';')) {
                        val eq = pair.indexOf('=')
                        if (eq <= 0) continue
                        val cName = pair.substring(0, eq).trim()
                        val cVal = pair.substring(eq + 1).trim()
                        if (cName.isNotBlank() && cVal.isNotBlank() && cVal != "deleted") {
                            result.removeAll { it.name == cName }
                            result.add(
                                Cookie.Builder()
                                    .name(cName)
                                    .value(cVal)
                                    .domain(url.host)
                                    .path("/")
                                    .build()
                            )
                        }
                    }
                }
            }

            // Inject manual bb_session cookie if configured via Settings / Wi-Fi Phone Remote
            val manualCookie = settingsRepository.settings.value.rutrackerSessionCookie.trim()
            if (manualCookie.isNotBlank() && result.none { it.name == "bb_session" }) {
                val cleanValue = manualCookie.removePrefix("bb_session=").substringBefore(';').trim()
                if (cleanValue.isNotBlank()) {
                    result.add(
                        Cookie.Builder()
                            .name("bb_session")
                            .value(cleanValue)
                            .domain(url.host)
                            .path("/")
                            .build()
                    )
                }
            }
            return result
        }
    }

    /**
     * Synchronizes bb_session from Android's WebView CookieManager (including Path=/forum/)
     * into AppSettings SharedPreferences so the account remains permanently logged in across app restarts.
     */
    fun syncSessionFromWebView(): Boolean {
        return runCatching {
            val s = settingsRepository.settings.value
            val cm = CookieManager.getInstance()
            // Query /forum/index.php explicitly because RuTracker sets bb_session with Path=/forum/!
            val cookieCandidates = listOf(
                cm.getCookie("${s.forumBaseUrl}/index.php").orEmpty(),
                cm.getCookie("${s.forumBaseUrl}/").orEmpty(),
                cm.getCookie(s.normalizedBaseUrl).orEmpty()
            ).joinToString("; ")

            val extractedSession = cookieCandidates.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("bb_session=") }
                ?.substringAfter("bb_session=")
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "deleted" }

            if (extractedSession != null) {
                if (s.rutrackerSessionCookie != extractedSession) {
                    settingsRepository.updateSettings { it.copy(rutrackerSessionCookie = extractedSession) }
                }
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun hasActiveSession(): Boolean {
        val savedCookie = settingsRepository.settings.value.rutrackerSessionCookie
        if (savedCookie.isNotBlank() && savedCookie != "deleted") return true
        if (syncSessionFromWebView()) return true
        return cookieStore.values.any { list ->
            synchronized(list) {
                list.any { it.name == "bb_session" && it.value.isNotBlank() && it.value != "deleted" }
            }
        }
    }

    fun clearSession(clearSavedUsername: Boolean = true) {
        // Remove RuTracker auth cookies while preserving cf_clearance so Cloudflare check stays valid
        cookieStore.values.forEach { list ->
            synchronized(list) {
                list.removeAll { it.name.startsWith("bb_") }
            }
        }
        persistCookies()

        runCatching {
            val s = settingsRepository.settings.value
            val base = s.normalizedBaseUrl
            val forumSlash = "${s.forumBaseUrl}/"
            val host = HttpUrl.run { base.toHttpUrlOrNull()?.host } ?: "rutracker.org"
            val cm = CookieManager.getInstance()
            listOf("bb_session", "bb_data", "bb_ssl").forEach { cookieName ->
                cm.setCookie(base, "$cookieName=deleted; Max-Age=0; Path=/")
                cm.setCookie(forumSlash, "$cookieName=deleted; Max-Age=0; Path=/forum/")
                cm.setCookie("https://$host", "$cookieName=deleted; Max-Age=0; Domain=.$host; Path=/")
                cm.setCookie("https://$host/forum/", "$cookieName=deleted; Max-Age=0; Domain=.$host; Path=/forum/")
            }
            cm.flush()
        }

        if (clearSavedUsername) {
            settingsRepository.saveUserProfile(null)
        }
        settingsRepository.updateSettings {
            it.copy(
                rutrackerSessionCookie = "",
                rutrackerUsername = if (clearSavedUsername) "" else it.rutrackerUsername
            )
        }
    }

    fun getClient(): OkHttpClient {
        val current = settingsRepository.settings.value
        val existing = cachedClient
        if (existing != null && cachedSettingsSnapshot == current) {
            return existing
        }
        val built = buildOkHttpClient(current)
        cachedSettingsSnapshot = current
        cachedClient = built
        return built
    }

    private fun buildOkHttpClient(settings: AppSettings): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", effectiveUserAgent)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8")
                    .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
                    .build()
                chain.proceed(req)
            }

        if (settings.proxyType != ProxyType.NONE && settings.proxyHost.isNotBlank()) {
            val proxyKind = when (settings.proxyType) {
                ProxyType.SOCKS5 -> Proxy.Type.SOCKS
                ProxyType.HTTP -> Proxy.Type.HTTP
                ProxyType.NONE -> Proxy.Type.DIRECT
            }
            builder.proxy(Proxy(proxyKind, InetSocketAddress(settings.proxyHost.trim(), settings.proxyPort)))

            if (settings.proxyUser.isNotBlank()) {
                if (settings.proxyType == ProxyType.HTTP) {
                    builder.proxyAuthenticator { _, response ->
                        val credential = Credentials.basic(settings.proxyUser, settings.proxyPassword)
                        response.request.newBuilder()
                            .header("Proxy-Authorization", credential)
                            .build()
                    }
                } else if (settings.proxyType == ProxyType.SOCKS5) {
                    Authenticator.setDefault(object : Authenticator() {
                        override fun getPasswordAuthentication(): PasswordAuthentication? {
                            if (requestingHost.equals(settings.proxyHost.trim(), ignoreCase = true)) {
                                return PasswordAuthentication(
                                    settings.proxyUser,
                                    settings.proxyPassword.toCharArray()
                                )
                            }
                            return null
                        }
                    })
                }
            }
        }
        return builder.build()
    }

    suspend fun getHtml(url: String, referer: String? = null, timeoutMs: Long? = null): String = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder().url(url)
        if (!referer.isNullOrBlank()) {
            reqBuilder.header("Referer", referer)
        }
        val call = getClient().newCall(reqBuilder.build())
        if (timeoutMs != null) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        call.execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            val contentType = response.header("Content-Type").orEmpty()
            val charset = when {
                contentType.contains("utf-8", ignoreCase = true) -> Charsets.UTF_8
                contentType.contains("1251", ignoreCase = true) -> win1251
                else -> detectHtmlCharset(bytes)
            }
            val html = String(bytes, charset)

            if (isCloudflareChallenge(response.code, html)) {
                throw IOException(
                    "Cloudflare запросил проверку браузера (HTTP ${response.code}) на вашем VPN IP. Нажмите «Открыть в браузере» и подтвердите вход вручную, либо смените сервер VPN."
                )
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} при обращении к $url")
            }
            if (html.isBlank()) {
                throw IOException("Пустой ответ от сервера $url")
            }
            html
        }
    }

    suspend fun downloadBytes(url: String, referer: String? = null): ByteArray = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder().url(url)
        if (!referer.isNullOrBlank()) {
            reqBuilder.header("Referer", referer)
        }
        getClient().newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} при скачивании $url")
            }
            response.body?.bytes() ?: throw IOException("Пустой файл")
        }
    }

    fun encodeWin1251Query(text: String): String =
        URLEncoder.encode(text, "windows-1251")

    /**
     * Standard form login to RuTracker without ever attempting to solve or bypass CAPTCHAs.
     * If RuTracker requests a CAPTCHA, returns LoginResult.CaptchaRequired so the user can log in
     * normally in their phone browser and send their bb_session cookie via the Wi-Fi Remote.
     */
    suspend fun login(username: String, password: String): LoginResult = withContext(Dispatchers.IO) {
        try {
            // Clear previous bb_session before attempting fresh login while keeping typed username intact
            clearSession(clearSavedUsername = false)

            val settings = settingsRepository.settings.value
            val loginUrl = "${settings.forumBaseUrl}/login.php"

            // Encode form fields in Windows-1251 ("Вход" = %C2%F5%EE%E4)
            val bodyString = buildString {
                append("login_username=").append(URLEncoder.encode(username, "windows-1251"))
                append("&login_password=").append(URLEncoder.encode(password, "windows-1251"))
                append("&login=%C2%F5%EE%E4")
            }
            val requestBody = bodyString.toRequestBody(
                "application/x-www-form-urlencoded; charset=windows-1251".toMediaType()
            )

            val request = Request.Builder()
                .url(loginUrl)
                .header("Referer", "${settings.forumBaseUrl}/login.php")
                .post(requestBody)
                .build()

            getClient().newCall(request).execute().use { response ->
                val bytes = response.body?.bytes() ?: ByteArray(0)
                val html = String(bytes, detectHtmlCharset(bytes))

                if (isCloudflareChallenge(response.code, html)) {
                    return@withContext LoginResult.CloudflareBlocked
                }

                if (RuTrackerHtmlParser.hasLoginCaptcha(html)) {
                    return@withContext LoginResult.CaptchaRequired
                }

                val hasLoginFormAgain = html.contains("name=\"login_username\"", ignoreCase = true)
                val detectedUser = RuTrackerHtmlParser.detectLoggedInUser(html)

                if (detectedUser != null || (!hasLoginFormAgain && hasActiveSession())) {
                    val finalName = detectedUser ?: username
                    val sessionVal = settingsRepository.settings.value.rutrackerSessionCookie
                    if (sessionVal.isNotBlank()) {
                        runCatching {
                            val cm = CookieManager.getInstance()
                            cm.setCookie(settings.normalizedBaseUrl, "bb_session=$sessionVal; Path=/")
                            cm.flush()
                        }
                    }
                    settingsRepository.updateSettings { it.copy(rutrackerUsername = finalName) }
                    return@withContext LoginResult.Success(finalName)
                }

                return@withContext LoginResult.Error("Неверный логин или пароль")
            }
        } catch (e: Exception) {
            LoginResult.Error(e.localizedMessage ?: "Ошибка подключения к RuTracker")
        }
    }

    private fun isCloudflareChallenge(code: Int, html: String): Boolean {
        if (html.contains("<title>Just a moment...</title>", ignoreCase = true) ||
            html.contains("challenges.cloudflare.com", ignoreCase = true) ||
            html.contains("_cf_chl_opt", ignoreCase = true)
        ) {
            return true
        }
        return (code == 403 || code == 503) && html.contains("cloudflare", ignoreCase = true)
    }

    private fun detectHtmlCharset(bytes: ByteArray): Charset {
        val headAscii = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
        return if (headAscii.contains("utf-8", ignoreCase = true)) Charsets.UTF_8 else win1251
    }

    private fun rootDomain(host: String): String {
        val parts = host.split('.')
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host
    }

    private fun persistCookies() {
        val serialized = buildList {
            cookieStore.forEach { (domain, cookies) ->
                cookies.forEach { c ->
                    add("$domain|${c.name}|${c.value}|${c.domain}|${c.path}|${c.expiresAt}")
                }
            }
        }.toSet()
        cookiePrefs.edit().putStringSet("cookies_v1", serialized).apply()
    }

    private fun loadPersistedCookies() {
        val saved = cookiePrefs.getStringSet("cookies_v1", emptySet()).orEmpty()
        val now = System.currentTimeMillis()
        for (entry in saved) {
            val parts = entry.split('|')
            if (parts.size != 6) continue
            val expiresAt = parts[5].toLongOrNull() ?: continue
            if (expiresAt <= now) continue
            runCatching {
                val cookie = Cookie.Builder()
                    .name(parts[1])
                    .value(parts[2])
                    .domain(parts[3])
                    .path(parts[4])
                    .expiresAt(expiresAt)
                    .build()
                cookieStore.getOrPut(parts[0]) { mutableListOf() }.add(cookie)
            }
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    }
}
