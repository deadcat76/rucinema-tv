package com.dlna.rucinema.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import com.dlna.rucinema.torrent.EpisodeNameParser

object ExternalPlayerLauncher {

    /**
     * Opens the active HTTP torrent stream (local libtorrent4j HTTP Range server or TorrServer)
     * in an installed external Android TV video player such as Vimu, VLC, Just Player, or MX Player.
     */
    fun launch(
        context: Context,
        streamUrl: String,
        title: String,
        fileName: String,
        resumePositionMs: Long = 0L
    ): Boolean {
        val mimeType = EpisodeNameParser.guessMimeType(fileName)
        val uri = streamUrl.toUri()

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Universal metadata extras supported across Vimu, VLC, MX Player, and Just Player
            putExtra("title", title)
            putExtra("forcename", title) // Vimu Media Player
            if (resumePositionMs > 5_000L) {
                putExtra("position", resumePositionMs.toInt()) // MX Player / Just Player
                putExtra("extra_position", resumePositionMs)   // VLC for Android TV
                putExtra("startfrom", resumePositionMs.toInt()) // Vimu Media Player
            }
        }

        return try {
            context.startActivity(Intent.createChooser(viewIntent, "Выберите видеоплеер").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        } catch (_: ActivityNotFoundException) {
            // Fallback with generic video/* MIME if no app registered specific container subtype
            try {
                val genericIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "video/*")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("title", title)
                }
                context.startActivity(genericIntent)
                true
            } catch (_: Exception) {
                Toast.makeText(
                    context,
                    "На приставке не найдено внешних видеоплееров (установите VLC или Vimu, либо используйте встроенный плеер)",
                    Toast.LENGTH_LONG
                ).show()
                false
            }
        }
    }
}
