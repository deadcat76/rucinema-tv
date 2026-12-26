package com.dlna.rucinema.remote

import java.util.UUID

/** An unguessable capability per pairing session. Never serve settings at the bare address. */
internal class RemoteAccess {
    val path = "/remote/" + UUID.randomUUID().toString().replace("-", "")

    fun route(uri: String, method: String): String? = when {
        method == "GET" && uri == path -> "/"
        method == "POST" && uri == "$path/play" -> "/play"
        method == "POST" && uri == "$path/login" -> "/login"
        method == "POST" && uri == "$path/save-network" -> "/save-network"
        else -> null
    }
}
