package com.dlna.rucinema.ui

import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.network.LoginResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import java.util.Locale

internal data class AccountSettingsUiState(
    val browserOverlayUrl: String? = null,
    val browserPrefillUsername: String = "",
    val browserAutoCloseOnLogin: Boolean = false,
    val isLoggedIn: Boolean = false,
    val isLoggingIn: Boolean = false,
    val isRefreshingProfile: Boolean = false,
    val settingsStatusBanner: String? = null,
    val cacheSizeFormatted: String = "0 МБ"
)

/**
 * Coordinates RuTracker authentication, browser verification overlay, user profile refresh,
 * TorrServer health check, and local torrent cache management independently of AndroidViewModel.
 */
internal class AccountSettingsController(
    private val readState: () -> AccountSettingsUiState,
    private val updateState: ((AccountSettingsUiState) -> AccountSettingsUiState) -> Unit,
    private val forumBaseUrl: () -> String,
    private val hasActiveSession: () -> Boolean,
    private val syncSessionFromWebView: () -> Unit,
    private val clearSession: () -> Unit,
    private val login: suspend (username: String, password: String) -> LoginResult,
    private val fetchAndCacheUserProfile: suspend () -> RuTrackerUserProfile?,
    private val updateSettings: ((AppSettings) -> AppSettings) -> Unit,
    private val checkTorrServerConnection: suspend () -> Result<String>,
    private val clearLocalCache: () -> Long,
    private val getLocalCacheBytes: () -> Long,
    private val onReloadCatalog: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private var profileJob: Job? = null
    private var loginJob: Job? = null

    fun openBrowserVerification(
        targetPath: String = "viewforum.php?f=252",
        prefillUsername: String = "",
        autoCloseOnLogin: Boolean = false
    ) {
        val url = "${forumBaseUrl()}/$targetPath"
        updateState {
            it.copy(
                browserOverlayUrl = url,
                browserPrefillUsername = prefillUsername,
                browserAutoCloseOnLogin = autoCloseOnLogin
            )
        }
    }

    fun onBrowserLoggedInUserDetected(scope: CoroutineScope, username: String) {
        if (username.isNotBlank()) {
            syncSessionFromWebView()
            updateSettings { it.copy(rutrackerUsername = username) }
            updateState {
                it.copy(
                    isLoggedIn = true,
                    settingsStatusBanner = "✓ Аккаунт $username закреплён в приложении"
                )
            }
            refreshUserProfile(scope, silent = true)
        }
    }

    fun closeBrowserOverlay(scope: CoroutineScope, reloadAfterClose: Boolean) {
        val active = hasActiveSession()
        updateState {
            it.copy(
                browserOverlayUrl = null,
                isLoggedIn = active
            )
        }
        if (active) {
            refreshUserProfile(scope, silent = true)
        }
        if (reloadAfterClose) {
            onReloadCatalog()
        }
    }

    fun refreshUserProfile(scope: CoroutineScope, silent: Boolean = false) {
        profileJob?.cancel()
        if (!silent) {
            updateState {
                it.copy(
                    isRefreshingProfile = true,
                    settingsStatusBanner = "Синхронизация профиля RuTracker..."
                )
            }
        }
        profileJob = scope.launch {
            val result = runCatching { fetchAndCacheUserProfile() }
            ensureActive()
            result
                .onSuccess { profile ->
                    if (profile != null) {
                        updateState {
                            it.copy(
                                isLoggedIn = true,
                                isRefreshingProfile = false,
                                settingsStatusBanner = if (silent) it.settingsStatusBanner else "✓ Статистика профиля ${profile.username} обновлена"
                            )
                        }
                    } else {
                        updateState { it.copy(isRefreshingProfile = false) }
                    }
                }
                .onFailure { err ->
                    updateState {
                        it.copy(
                            isRefreshingProfile = false,
                            settingsStatusBanner = if (silent) it.settingsStatusBanner else "Не удалось обновить профиль: ${err.localizedMessage}"
                        )
                    }
                }
        }
    }

    fun updateAppSettings(transform: (AppSettings) -> AppSettings) {
        updateSettings(transform)
        updateState { it.copy(isLoggedIn = hasActiveSession()) }
    }

    fun loginToRuTracker(scope: CoroutineScope, username: String, password: String) {
        if (username.isBlank() || password.isBlank()) {
            updateState { it.copy(settingsStatusBanner = "Введите логин и пароль RuTracker") }
            return
        }
        if (readState().isLoggingIn) return
        profileJob?.cancel()

        updateSettings { it.copy(rutrackerUsername = username) }
        updateState {
            it.copy(
                isLoggingIn = true,
                isRefreshingProfile = false,
                settingsStatusBanner = "Выполняется вход на RuTracker для $username..."
            )
        }
        loginJob = scope.launch {
            val res = login(username, password)
            ensureActive()
            when (res) {
                is LoginResult.Success -> {
                    updateState {
                        it.copy(
                            isLoggingIn = false,
                            isLoggedIn = true,
                            settingsStatusBanner = "✓ Аккаунт ${res.username} закреплён! Загружаем статистику профиля..."
                        )
                    }
                    refreshUserProfile(scope, silent = true)
                    onReloadCatalog()
                }
                LoginResult.CloudflareBlocked -> {
                    updateState {
                        it.copy(
                            isLoggingIn = false,
                            settingsStatusBanner = "Cloudflare запросил вход через браузер на этом VPN IP — введите пароль в открывшемся окне."
                        )
                    }
                    openBrowserVerification(
                        targetPath = "login.php",
                        prefillUsername = username,
                        autoCloseOnLogin = true
                    )
                }
                LoginResult.CaptchaRequired -> {
                    updateState {
                        it.copy(
                            isLoggingIn = false,
                            settingsStatusBanner = "RuTracker запросил CAPTCHA — завершите вход в открывшемся окне браузера."
                        )
                    }
                    openBrowserVerification(
                        targetPath = "login.php",
                        prefillUsername = username,
                        autoCloseOnLogin = true
                    )
                }
                is LoginResult.Error -> {
                    updateState {
                        it.copy(
                            isLoggingIn = false,
                            isLoggedIn = hasActiveSession(),
                            settingsStatusBanner = "Ошибка входа: ${res.message}"
                        )
                    }
                }
            }
        }
    }

    fun logoutRuTracker() {
        profileJob?.cancel()
        loginJob?.cancel()
        clearSession()
        updateState {
            it.copy(
                isLoggedIn = false,
                isRefreshingProfile = false,
                isLoggingIn = false,
                settingsStatusBanner = "Вы вышли из аккаунта. Приложение работает в гостевом режиме."
            )
        }
    }

    fun testTorrServerConnection(scope: CoroutineScope) {
        updateState { it.copy(settingsStatusBanner = "Проверяем подключение к TorrServer...") }
        scope.launch {
            checkTorrServerConnection()
                .onSuccess { version ->
                    updateState {
                        it.copy(settingsStatusBanner = "TorrServer успешно подключён ($version)")
                    }
                }
                .onFailure { err ->
                    updateState {
                        it.copy(settingsStatusBanner = "Не удалось связаться с TorrServer: ${err.localizedMessage}")
                    }
                }
        }
    }

    fun clearTorrentCache(scope: CoroutineScope) {
        scope.launch(ioDispatcher) {
            val freed = clearLocalCache()
            val mb = freed / (1024.0 * 1024.0)
            refreshCacheSize(scope)
            updateState {
                it.copy(settingsStatusBanner = String.format(Locale.getDefault(), "Кэш торрентов очищен (освобождено %.1f МБ)", mb))
            }
        }
    }

    fun refreshCacheSize(scope: CoroutineScope) {
        scope.launch(ioDispatcher) {
            val bytes = getLocalCacheBytes()
            val formatted = formatCacheSize(bytes)
            updateState { it.copy(cacheSizeFormatted = formatted) }
        }
    }

    companion object {
        internal fun formatCacheSize(bytes: Long): String {
            return if (bytes >= 1024L * 1024L * 1024L) {
                String.format(Locale.getDefault(), "%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0))
            } else {
                String.format(Locale.getDefault(), "%.0f МБ", bytes / (1024.0 * 1024.0))
            }
        }
    }
}
