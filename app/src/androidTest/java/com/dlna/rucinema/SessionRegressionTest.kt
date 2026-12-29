package com.dlna.rucinema

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.security.NetworkSecurityPolicy
import androidx.test.platform.app.InstrumentationRegistry
import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.data.continueWatching
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.torrent.LocalTorrentHttpServer
import com.dlna.rucinema.torrent.ownedTorrentHandle
import org.junit.Assert.*
import org.junit.Test
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class SessionRegressionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun localStreamUsesHttpWhileRemoteHostsRequireHttps() {
        val policy = NetworkSecurityPolicy.getInstance()
        assertTrue(policy.isCleartextTrafficPermitted("127.0.0.1"))
        assertTrue(policy.isCleartextTrafficPermitted("localhost"))
        assertFalse(policy.isCleartextTrafficPermitted("192.168.1.20"))
        assertFalse(policy.isCleartextTrafficPermitted("example.org"))
        val server = LocalTorrentHttpServer()
        try {
            server.ensureStarted()
            val connection = URL("http://127.0.0.1:${server.listeningPort}/stream").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 3000
                connection.readTimeout = 3000
                // The server responds even before a torrent has been registered.
                assertEquals(HttpURLConnection.HTTP_NOT_FOUND, connection.responseCode)
            } finally {
                connection.disconnect()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun savedEpisodesSurviveReopeningAndContinueAtNextFile() {
        val prefsName = "episodes_" + UUID.randomUUID()
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences(prefsName, mode)
        }
        try {
            val store = SettingsRepository(isolated)
            val show = ReleaseItem("123", "Тест", "Тест", isSeries = true)
            val next = TorrentVideoFile(19, "E03.mkv", "S02/E03.mkv", 123, "Сезон 2 • Серия 03")
            store.recordWatchProgress(show, 4, "E01", 32000, 120000)
            store.recordWatchProgress(show, 9, "E02", 119000, 120000, next)
            val restored = SettingsRepository(isolated).history.value
            assertEquals(listOf(9, 4), restored.map { it.lastFileIndex })
            val card = restored.continueWatching().single()
            assertEquals(next.index, card.lastFileIndex)
            assertEquals(next.episodeLabel, card.lastFileName)
            assertEquals(0L, card.positionMs)
        } finally {
            context.deleteSharedPreferences(prefsName)
        }
    }

    @Test
    fun logoutRejectsLateProfileOnDiskAndAllowsNewAccount() {
        val prefsName = "profile_test_" + UUID.randomUUID()
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences(prefsName, mode)
        }
        try {
            val store = SettingsRepository(isolated)
            val old = RuTrackerUserProfile("first")
            assertTrue(store.commitProfile(store.profileRevision, old))
            val revision = store.profileRevision
            store.clearAccount(true)
            assertFalse(store.commitProfile(revision, old))
            val afterLogout = SettingsRepository(isolated)
            assertNull(afterLogout.userProfile.value)
            assertEquals("", afterLogout.settings.value.rutrackerUsername)
            assertTrue(store.commitProfile(store.profileRevision, RuTrackerUserProfile("second")))
            assertFalse(store.commitProfile(revision, old))
            assertEquals("second", SettingsRepository(isolated).userProfile.value?.username)
        } finally {
            context.deleteSharedPreferences(prefsName)
        }
    }

    @Test
    fun sameTorrentInNewDirectorySurvivesDelayedCleanup() {
        // Private local fixture, no trackers, DHT or external peers.
        val info = TorrentInfo.bdecode(
            ("d4:infod6:lengthi1e4:name5:a.mkv12:piece lengthi16384e6:pieces20:" +
                "012345678901234567897:privatei1eee").toByteArray()
        )
        val root = File(context.cacheDir, "session-test-" + UUID.randomUUID())
        val first = File(root, "stream_first").apply { mkdirs() }
        val second = File(root, "stream_second").apply { mkdirs() }
        val manager = SessionManager()
        val hash = info.infoHashes().best
        fun awaitCondition(condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 8000
            while (!condition()) {
                check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for libtorrent" }
                SystemClock.sleep(50)
            }
        }
        try {
            manager.start(SessionParams(SettingsPack().apply {
                isEnableDht = false
                isEnableLsd = false
                listenInterfaces("127.0.0.1:0")
            }))
            manager.download(info, first)
            awaitCondition { manager.find(hash)?.isValid == true }
            val initial = checkNotNull(ownedTorrentHandle(first, manager.find(hash)) { it.savePath() })
            manager.remove(initial)
            awaitCondition { manager.find(hash)?.isValid != true }
            manager.download(info, second)
            awaitCondition { manager.find(hash)?.isValid == true }
            ownedTorrentHandle(first, manager.find(hash)) { it.savePath() }?.let { manager.remove(it) }
            val current = checkNotNull(ownedTorrentHandle(second, manager.find(hash)) { it.savePath() })
            assertTrue(current.isValid)
            assertNull(ownedTorrentHandle(first, current) { it.savePath() })
        } finally {
            manager.stop()
            root.deleteRecursively()
        }
    }
}
