package com.dlna.rucinema.ui.screens

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dlna.rucinema.ui.components.TvActionButton
import com.dlna.rucinema.ui.theme.CinemaColors

/**
 * Standard visible in-app WebView allowing the user themselves to complete browser verification
 * or log into their RuTracker account directly in the UI, sharing cookies via Android CookieManager.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserVerifyOverlay(
    initialUrl: String,
    prefillUsername: String = "",
    autoCloseOnLoginSuccess: Boolean = false,
    onUserDetected: (String) -> Unit,
    onDoneAndReload: () -> Unit,
    onCancel: () -> Unit
) {
    BackHandler(onBack = onDoneAndReload)

    var loadProgress by remember { mutableIntStateOf(0) }
    var currentTitle by remember { mutableStateOf(initialUrl) }
    var detectedUsername by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CinemaColors.Surface)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (detectedUsername != null) {
                        "✓ Авторизован как $detectedUsername — нажмите «Готово» справа"
                    } else {
                        "Окно браузера RuTracker (пройдите проверку или войдите и нажмите «Готово»)"
                    },
                    color = if (detectedUsername != null) CinemaColors.Emerald else CinemaColors.Gold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = currentTitle,
                    color = CinemaColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvActionButton(
                    text = "Готово — загрузить подборки",
                    icon = Icons.Default.Check,
                    isPrimary = true,
                    compact = true,
                    onClick = {
                        runCatching { CookieManager.getInstance().flush() }
                        onDoneAndReload()
                    }
                )
                TvActionButton(
                    text = "Закрыть",
                    icon = Icons.Default.Close,
                    compact = true,
                    onClick = onCancel
                )
            }
        }

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = CinemaColors.Crimson,
                trackColor = CinemaColors.SurfaceElevated
            )
        }

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    isFocusable = true
                    isFocusableInTouchMode = true

                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            currentTitle = view?.title?.takeIf { it.isNotBlank() } ?: url.orEmpty()
                            runCatching { CookieManager.getInstance().flush() }
                            // Pre-fill username field on login.php for TV remote convenience (never auto-submitting)
                            if (prefillUsername.isNotBlank()) {
                                val escapedUser = prefillUsername.replace("\\", "\\\\").replace("'", "\\'")
                                view?.evaluateJavascript(
                                    "(function(){ var inp = document.querySelector('input[name=\"login_username\"]'); if (inp && !inp.value) { inp.value = '$escapedUser'; } })();",
                                    null
                                )
                            }

                            view?.evaluateJavascript(
                                "(function(){ var el = document.getElementById('logged-in-username'); return el ? el.textContent.trim() : ''; })();"
                            ) { rawJsResult ->
                                val cleaned = rawJsResult
                                    ?.trim()
                                    ?.removeSurrounding("\"")
                                    ?.takeIf { it.isNotBlank() && it != "null" }
                                if (cleaned != null) {
                                    detectedUsername = cleaned
                                    runCatching { CookieManager.getInstance().flush() }
                                    onUserDetected(cleaned)
                                    if (autoCloseOnLoginSuccess) {
                                        onDoneAndReload()
                                    }
                                }
                            }
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                        }
                    }

                    loadUrl(initialUrl)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White)
        )
    }
}
