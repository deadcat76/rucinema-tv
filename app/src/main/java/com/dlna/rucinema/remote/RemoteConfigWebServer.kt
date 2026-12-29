package com.dlna.rucinema.remote

import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.data.model.ProxyType
import com.dlna.rucinema.data.model.StreamEngineMode
import fi.iki.elonen.NanoHTTPD

sealed class PhoneRemoteCommand {
    data class OpenTopicOrSearch(val queryOrUrl: String) : PhoneRemoteCommand()
    data class PlayDirectMagnet(val magnetUri: String, val title: String) : PhoneRemoteCommand()
    data class LoginRequested(val username: String, val password: String) : PhoneRemoteCommand()
    data object ReloadCatalog : PhoneRemoteCommand()
}

class RemoteConfigWebServer(
    port: Int = 8095,
    private val settingsRepository: SettingsRepository,
    private val onCommand: (PhoneRemoteCommand) -> Unit
) : NanoHTTPD(port) {

    private val access = RemoteAccess()

    fun startSafely(): Int {
        if (!isAlive) {
            runCatching { start(SOCKET_READ_TIMEOUT, true) }
                .onFailure {
                    // Fallback if 8095 is occupied
                    return -1
                }
        }
        return listeningPort
    }

    fun getAccessUrl(): String {
        val ip = QrCodeGenerator.getLocalWifiIpAddress()
        val p = if (listeningPort > 0) listeningPort else 8095
        return "http://$ip:$p${access.path}"
    }

    override fun serve(session: IHTTPSession): Response {
        val route = access.route(session.uri, session.method.name)
            ?: return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Scan the QR code on TV")
        var flashMessage: String? = null

        if (session.method == Method.POST) {
            val files = HashMap<String, String>()
            try {
                session.parseBody(files)
            } catch (_: Exception) {
                return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Invalid form")
            }
            val params: Map<String, String> = session.parameters.mapValues { it.value.firstOrNull().orEmpty() }

            when (route) {
                "/play" -> {
                    val raw = params["target"]?.trim().orEmpty()
                    if (raw.startsWith("magnet:", ignoreCase = true)) {
                        onCommand(
                            PhoneRemoteCommand.PlayDirectMagnet(
                                magnetUri = raw,
                                title = params["title"]?.trim().takeUnless { it.isNullOrBlank() }
                                    ?: "Magnet-поток с телефона"
                            )
                        )
                        flashMessage = "Magnet-поток отправлен на экран Xiaomi Mi Box S!"
                    } else if (raw.isNotBlank()) {
                        onCommand(PhoneRemoteCommand.OpenTopicOrSearch(raw))
                        flashMessage = "Запрос отправлен на экран телевизора!"
                    }
                }

                "/save-network" -> {
                    val baseUrl = params["baseUrl"]?.trim().takeUnless { it.isNullOrBlank() }
                        ?: "https://rutracker.org"
                    val proxyType = runCatching {
                        ProxyType.valueOf(params["proxyType"].orEmpty())
                    }.getOrDefault(ProxyType.NONE)
                    val proxyHost = params["proxyHost"]?.trim().orEmpty()
                    val proxyPort = params["proxyPort"]?.trim()?.toIntOrNull() ?: 1080
                    val proxyUser = params["proxyUser"]?.trim().orEmpty()
                    val proxyPass = params["proxyPassword"].orEmpty()
                    val engineMode = runCatching {
                        StreamEngineMode.valueOf(params["streamMode"].orEmpty())
                    }.getOrDefault(StreamEngineMode.BUILT_IN)
                    val torrUrl = params["torrServerUrl"]?.trim().takeUnless { it.isNullOrBlank() }
                        ?: "http://127.0.0.1:8090"
                    val cookie = params["sessionCookie"]?.trim().orEmpty()

                    settingsRepository.updateSettings { prev ->
                        prev.copy(
                            baseUrl = baseUrl,
                            proxyType = proxyType,
                            proxyHost = proxyHost,
                            proxyPort = proxyPort,
                            proxyUser = proxyUser,
                            proxyPassword = proxyPass.ifBlank { prev.proxyPassword },
                            streamEngineMode = engineMode,
                            torrServerUrl = torrUrl,
                            rutrackerSessionCookie = if (cookie.isNotBlank()) cookie else prev.rutrackerSessionCookie
                        )
                    }
                    onCommand(PhoneRemoteCommand.ReloadCatalog)
                    flashMessage = "Настройки сохранены и подборки обновляются на ТВ!"
                }

                "/login" -> {
                    val user = params["rtUser"]?.trim().orEmpty()
                    val pass = params["rtPass"].orEmpty()
                    if (user.isNotBlank() && pass.isNotBlank()) {
                        onCommand(PhoneRemoteCommand.LoginRequested(user, pass))
                        flashMessage = "Запрос входа отправлен на приставку (результат отобразится на ТВ)."
                    }
                }
            }
        }

        val html = renderMobileHtml(flashMessage)
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'")
        }
    }

    private fun renderMobileHtml(flash: String?): String {
        val s = settingsRepository.settings.value
        val flashBlock = if (!flash.isNullOrBlank()) {
            """<div class="alert">${escapeHtml(flash)}</div>"""
        } else {
            ""
        }

        return """
<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1"/>
<title>RuCinema TV • Пульт Mi Box S</title>
<style>
  body { background:#090d16; color:#f8fafc; font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; margin:0; padding:16px; }
  .wrap { max-width:520px; margin:0 auto; }
  h1 { font-size:21px; color:#f5c518; margin:0 0 4px 0; }
  .sub { color:#94a3b8; font-size:13px; margin-bottom:16px; }
  .card { background:#111827; border:1px solid #1f2937; border-radius:16px; padding:16px; margin-bottom:16px; }
  .card h2 { font-size:16px; margin:0 0 12px 0; color:#38bdf8; }
  label { display:block; font-size:12px; color:#94a3b8; margin:10px 0 4px; }
  input, select { width:100%; box-sizing:border-box; padding:11px 12px; border-radius:10px; border:1px solid #334155; background:#0b1120; color:#fff; font-size:14px; }
  button { width:100%; margin-top:14px; padding:12px; border:none; border-radius:10px; background:#e50914; color:#fff; font-weight:700; font-size:15px; cursor:pointer; }
  button.sec { background:#2563eb; }
  .alert { background:#065f46; color:#ecfdf5; padding:12px 14px; border-radius:12px; margin-bottom:14px; font-size:14px; font-weight:600; }
</style>
</head>
<body>
<div class="wrap">
  <h1>RuCinema TV • Xiaomi Mi Box S</h1>
  <div class="sub">Удалённая настройка и запуск фильмов со смартфона</div>
  $flashBlock

  <div class="card">
    <h2>▶ Быстрый запуск на экране ТВ</h2>
    <form method="POST" action="${access.path}/play">
      <label>Ссылка viewtopic.php, Magnet-ссылка или поисковый запрос</label>
      <input name="target" placeholder="https://rutracker.org/forum/viewtopic.php?t=... или magnet:?xt=..." required/>
      <button type="submit">Открыть на телевизоре</button>
    </form>
  </div>

  <div class="card">
    <h2>🔑 Вход в аккаунт RuTracker</h2>
    <form method="POST" action="${access.path}/login">
      <label>Логин RuTracker</label>
      <input name="rtUser" value="${escapeHtml(s.rutrackerUsername)}" placeholder="Ваш логин"/>
      <label>Пароль</label>
      <input type="password" name="rtPass" placeholder="Ваш пароль"/>
      <button class="sec" type="submit">Войти на приставке</button>
    </form>
  </div>

  <div class="card">
    <h2>🌐 Зеркало, Прокси, Cookie и TorrServer</h2>
    <form method="POST" action="${access.path}/save-network">
      <label>Зеркало RuTracker</label>
      <input name="baseUrl" value="${escapeHtml(s.baseUrl)}"/>

      <label>Тип прокси</label>
      <select name="proxyType">
        <option value="NONE" ${if (s.proxyType == ProxyType.NONE) "selected" else ""}>Без прокси (или VPN на роутере)</option>
        <option value="SOCKS5" ${if (s.proxyType == ProxyType.SOCKS5) "selected" else ""}>SOCKS5 прокси</option>
        <option value="HTTP" ${if (s.proxyType == ProxyType.HTTP) "selected" else ""}>HTTP прокси</option>
      </select>

      <label>Хост / IP прокси</label>
      <input name="proxyHost" value="${escapeHtml(s.proxyHost)}" placeholder="192.168.1.2 или proxy.example.com"/>

      <label>Порт прокси</label>
      <input name="proxyPort" type="number" value="${s.proxyPort}"/>

      <label>Логин прокси (необязательно)</label>
      <input name="proxyUser" value="${escapeHtml(s.proxyUser)}"/>

      <label>Пароль прокси (необязательно)</label>
      <input type="password" name="proxyPassword" placeholder="Оставьте пустым чтобы не менять"/>

      <label>Готовая cookie bb_session (если на сайте включена капча при входе)</label>
      <input type="password" name="sessionCookie" autocomplete="off" placeholder="Оставьте пустым, чтобы сохранить текущую сессию"/>

      <label>Движок потоковой передачи торрентов</label>
      <select name="streamMode">
        <option value="BUILT_IN" ${if (s.streamEngineMode == StreamEngineMode.BUILT_IN) "selected" else ""}>Встроенный в приложение (libtorrent4j)</option>
        <option value="TORRSERVER" ${if (s.streamEngineMode == StreamEngineMode.TORRSERVER) "selected" else ""}>TorrServer MatriX</option>
      </select>

      <label>Адрес TorrServer (для сетевого сервера требуется HTTPS)</label>
      <input name="torrServerUrl" value="${escapeHtml(s.torrServerUrl)}" placeholder="http://127.0.0.1:8090"/>

      <button type="submit">Сохранить настройки на ТВ</button>
    </form>
  </div>
</div>
</body>
</html>
        """.trimIndent()
    }

    private fun escapeHtml(input: String): String =
        input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
