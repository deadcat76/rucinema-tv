package com.dlna.rucinema

import com.dlna.rucinema.torrent.torrServerBaseUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrServerAddressTest {
    @Test
    fun keepsLocalHttpAndRemoteHttps() {
        assertEquals("http://127.0.0.1:8090", torrServerBaseUrl(""))
        assertEquals("http://localhost:8090", torrServerBaseUrl(" http://localhost:8090/ "))
        assertEquals("https://tv.example.org:8443/torr", torrServerBaseUrl("https://tv.example.org:8443/torr/"))
    }

    @Test
    fun rejectsNetworkHttpBeforeSendingCredentials() {
        for (host in listOf("192.168.1.20", "server.local", "localhost.example.org", "localhost@tv.example.org")) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                torrServerBaseUrl("http://$host:8090")
            }
            assertTrue(error.message.orEmpty().contains("HTTPS"))
        }
    }
}
