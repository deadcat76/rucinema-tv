package com.dlna.rucinema

import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.network.LoginResult
import com.dlna.rucinema.ui.AccountSettingsController
import com.dlna.rucinema.ui.AccountSettingsUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountSettingsControllerTest {

    private class Harness(dispatcher: CoroutineDispatcher) {
        val state = MutableStateFlow(AccountSettingsUiState())
        var settings = AppSettings()
        var activeSession = false
        var webViewSyncCount = 0
        var clearSessionCount = 0
        var reloadCatalogCount = 0
        var loginCalls = 0
        var loginHandler: suspend (String, String) -> LoginResult = { u, _ -> LoginResult.Success(u) }
        var profileHandler: suspend () -> RuTrackerUserProfile? = { null }
        var torrServerHandler: suspend () -> Result<String> = { Result.success("MatriX.134") }
        var cacheBytes = 0L
        var clearCacheHandler: () -> Long = {
            val prev = cacheBytes
            cacheBytes = 0L
            prev
        }

        val controller = AccountSettingsController(
            readState = { state.value },
            updateState = { transform -> state.value = transform(state.value) },
            forumBaseUrl = { settings.forumBaseUrl },
            hasActiveSession = { activeSession },
            syncSessionFromWebView = { webViewSyncCount++ },
            clearSession = {
                activeSession = false
                clearSessionCount++
            },
            login = { u, p ->
                loginCalls++
                loginHandler(u, p)
            },
            fetchAndCacheUserProfile = { profileHandler() },
            updateSettings = { transform -> settings = transform(settings) },
            checkTorrServerConnection = { torrServerHandler() },
            clearLocalCache = { clearCacheHandler() },
            getLocalCacheBytes = { cacheBytes },
            onReloadCatalog = { reloadCatalogCount++ },
            ioDispatcher = dispatcher
        )
    }

    @Test
    fun loginRejectsBlankCredentialsAndBlocksConcurrentDuplicateAttempt() = runTest {
        val harness = Harness(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<LoginResult>()
        harness.loginHandler = { _, _ -> gate.await() }

        harness.controller.loginToRuTracker(this, "", "secret")
        assertEquals(0, harness.loginCalls)
        assertTrue(harness.state.value.settingsStatusBanner!!.contains("Введите логин"))

        harness.controller.loginToRuTracker(this, "user1", "pass1")
        assertTrue(harness.state.value.isLoggingIn)
        harness.controller.loginToRuTracker(this, "user1", "pass1")
        testScheduler.runCurrent()
        assertEquals(1, harness.loginCalls)

        gate.complete(LoginResult.Error("Неверный пароль"))
        testScheduler.advanceUntilIdle()
        assertFalse(harness.state.value.isLoggingIn)
        assertTrue(harness.state.value.settingsStatusBanner!!.contains("Неверный пароль"))
    }

    @Test
    fun loginSuccessUpdatesSessionRefreshesProfileAndReloadsCatalog() = runTest {
        val harness = Harness(StandardTestDispatcher(testScheduler))
        var profileFetched = false
        harness.profileHandler = {
            profileFetched = true
            RuTrackerUserProfile(username = "tester")
        }

        harness.controller.loginToRuTracker(this, "tester", "pass")
        testScheduler.advanceUntilIdle()

        assertTrue(harness.state.value.isLoggedIn)
        assertFalse(harness.state.value.isLoggingIn)
        assertEquals("tester", harness.settings.rutrackerUsername)
        assertTrue(profileFetched)
        assertEquals(1, harness.reloadCatalogCount)
    }

    @Test
    fun cloudflareAndCaptchaOpenBrowserVerificationOverlay() = runTest {
        val harness = Harness(StandardTestDispatcher(testScheduler))
        harness.loginHandler = { _, _ -> LoginResult.CloudflareBlocked }

        harness.controller.loginToRuTracker(this, "alice", "pass")
        testScheduler.advanceUntilIdle()

        assertEquals("https://rutracker.org/forum/login.php", harness.state.value.browserOverlayUrl)
        assertEquals("alice", harness.state.value.browserPrefillUsername)
        assertTrue(harness.state.value.browserAutoCloseOnLogin)

        harness.loginHandler = { _, _ -> LoginResult.CaptchaRequired }
        harness.controller.loginToRuTracker(this, "bob", "pass")
        testScheduler.advanceUntilIdle()

        assertEquals("https://rutracker.org/forum/login.php", harness.state.value.browserOverlayUrl)
        assertEquals("bob", harness.state.value.browserPrefillUsername)
        assertTrue(harness.state.value.settingsStatusBanner!!.contains("CAPTCHA"))
    }

    @Test
    fun browserUserDetectedAndOverlayCloseSyncSessionAndReloadWhenRequested() = runTest {
        val harness = Harness(StandardTestDispatcher(testScheduler))
        harness.activeSession = true
        harness.profileHandler = { RuTrackerUserProfile(username = "webuser") }

        harness.controller.openBrowserVerification("login.php", prefillUsername = "webuser", autoCloseOnLogin = true)
        harness.controller.onBrowserLoggedInUserDetected(this, "webuser")
        testScheduler.advanceUntilIdle()

        assertEquals(1, harness.webViewSyncCount)
        assertEquals("webuser", harness.settings.rutrackerUsername)
        assertTrue(harness.state.value.isLoggedIn)

        harness.controller.closeBrowserOverlay(this, reloadAfterClose = true)
        testScheduler.advanceUntilIdle()
        assertNull(harness.state.value.browserOverlayUrl)
        assertEquals(1, harness.reloadCatalogCount)
    }

    @Test
    fun logoutClearsSessionAndUpdatesBanner() = runTest {
        val harness = Harness(StandardTestDispatcher(testScheduler))
        harness.activeSession = true
        harness.state.value = harness.state.value.copy(isLoggedIn = true)

        harness.controller.logoutRuTracker()

        assertEquals(1, harness.clearSessionCount)
        assertFalse(harness.state.value.isLoggedIn)
        assertTrue(harness.state.value.settingsStatusBanner!!.contains("гостевом режиме"))
    }

    @Test
    fun torrServerConnectionTestReportsSuccessAndFailure() = runTest {
        val harness = Harness(StandardTestDispatcher(testScheduler))
        harness.controller.testTorrServerConnection(this)
        testScheduler.advanceUntilIdle()
        assertTrue(harness.state.value.settingsStatusBanner!!.contains("MatriX.134"))

        harness.torrServerHandler = { Result.failure(IllegalStateException("Connection refused")) }
        harness.controller.testTorrServerConnection(this)
        testScheduler.advanceUntilIdle()
        assertTrue(harness.state.value.settingsStatusBanner!!.contains("Connection refused"))
    }

    @Test
    fun cacheRefreshAndClearFormatBytesInMbAndGb() = runTest {
        val harness = Harness(StandardTestDispatcher(testScheduler))
        harness.cacheBytes = 2L * 1024L * 1024L * 1024L // 2.00 GB
        harness.controller.refreshCacheSize(this)
        testScheduler.advanceUntilIdle()
        assertTrue(harness.state.value.cacheSizeFormatted.contains("ГБ"))

        harness.cacheBytes = 256L * 1024L * 1024L // 256 MB
        harness.controller.clearTorrentCache(this)
        testScheduler.advanceUntilIdle()
        assertTrue(harness.state.value.cacheSizeFormatted.contains("0 МБ"))
        assertTrue(harness.state.value.settingsStatusBanner!!.contains("Кэш торрентов очищен"))
    }

    @Test
    fun lateProfileCannotRestoreLoggedOutState() = runTest {
        val h = Harness(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<RuTrackerUserProfile>()
        h.activeSession = true
        h.profileHandler = { gate.await() }
        h.controller.refreshUserProfile(this)
        testScheduler.runCurrent()
        h.controller.logoutRuTracker()
        gate.complete(RuTrackerUserProfile("previous"))
        testScheduler.advanceUntilIdle()
        assertFalse(h.state.value.isLoggedIn)
    }}
