package com.dlna.rucinema.ui

/** Main-thread guard shared by explicit handoff and subsequent Ready statistics updates. */
internal class ExternalLaunchGate {
    private var lastUrl: String? = null

    fun claim(url: String): Boolean {
        if (url == lastUrl) return false
        lastUrl = url
        return true
    }

    fun reset() { lastUrl = null }
}
