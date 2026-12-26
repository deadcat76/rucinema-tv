package com.dlna.rucinema.remote

import android.graphics.Bitmap
import com.dlna.rucinema.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

internal class PhoneRemoteSession(
    private val settings: SettingsRepository,
    private val onCommand: (PhoneRemoteCommand) -> Unit
) {
    suspend fun serve(onReady: (String, Bitmap?) -> Unit) = withContext(Dispatchers.IO) {
        for (port in listOf(8095, 0)) {
            val server = RemoteConfigWebServer(port, settings, onCommand)
            try {
                if (server.startSafely() <= 0) continue
                val qr = QrCodeGenerator.generate(server.getAccessUrl())
                if (qr == null) break
                withContext(Dispatchers.Main) { onReady("Сканируйте QR-код", qr) }
                awaitCancellation()
            } finally {
                server.stop()
            }
        }
        withContext(Dispatchers.Main) { onReady("Не удалось запустить пульт", null) }
    }
}
