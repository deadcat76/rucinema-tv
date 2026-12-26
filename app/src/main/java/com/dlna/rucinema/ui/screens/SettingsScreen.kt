package com.dlna.rucinema.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dlna.rucinema.data.model.AppSettings
import com.dlna.rucinema.data.model.PlayerPreference
import com.dlna.rucinema.data.model.ProxyType
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.data.model.StreamEngineMode
import com.dlna.rucinema.ui.components.BentoCard
import com.dlna.rucinema.ui.components.BentoStatTile
import com.dlna.rucinema.ui.components.CinemaBadge
import com.dlna.rucinema.ui.components.TvActionButton
import com.dlna.rucinema.ui.theme.CinemaColors

private enum class SettingsSubTab(val label: String) {
    PROFILE("Профиль RuTracker"),
    STREAMING("Торренты и плеер"),
    NETWORK("Сеть и прокси"),
    REMOTE("Пульт с телефона")
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    userProfile: RuTrackerUserProfile?,
    favoritesCount: Int,
    watchedCount: Int,
    isLoggedIn: Boolean,
    isLoggingIn: Boolean,
    isRefreshingProfile: Boolean,
    statusBanner: String?,
    cacheSizeFormatted: String,
    phoneRemoteUrl: String,
    qrCodeBitmap: Bitmap?,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onLoginRuTracker: (String, String) -> Unit,
    onOpenBrowserLogin: () -> Unit,
    onOpenBrowserVerify: () -> Unit,
    onRefreshProfile: () -> Unit,
    onLogoutRuTracker: () -> Unit,
    onTestTorrServer: () -> Unit,
    onClearCache: () -> Unit,
    onReloadCatalog: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var activeSubTab by remember { mutableStateOf(SettingsSubTab.PROFILE) }

    var loginInput by remember { mutableStateOf(settings.rutrackerUsername) }
    var passwordInput by remember { mutableStateOf("") }
    var customMirrorInput by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var proxyHostInput by remember(settings.proxyHost) { mutableStateOf(settings.proxyHost) }
    var proxyPortInput by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    var torrUrlInput by remember(settings.torrServerUrl) { mutableStateOf(settings.torrServerUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 4.dp)
    ) {
        // Sub-navigation segmented capsule bar + live status pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(CinemaColors.GlassDock)
                    .border(1.dp, CinemaColors.GlassStroke, RoundedCornerShape(50))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SettingsSubTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        SettingsSubTab.PROFILE -> Icons.Default.AccountCircle
                        SettingsSubTab.STREAMING -> Icons.Default.Speed
                        SettingsSubTab.NETWORK -> Icons.Default.Language
                        SettingsSubTab.REMOTE -> Icons.Default.PhoneAndroid
                    }
                    TvActionButton(
                        text = tab.label,
                        icon = icon,
                        isSelected = activeSubTab == tab,
                        compact = true,
                        onClick = { activeSubTab = tab }
                    )
                }
            }

            if (!statusBanner.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .padding(start = 14.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x3338BDF8))
                        .border(1.dp, CinemaColors.IceBlue.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLoggingIn || isRefreshingProfile) {
                        CircularProgressIndicator(
                            color = CinemaColors.Gold,
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = statusBanner,
                        color = CinemaColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Main Bento Workspace for selected sub-tab
        Box(modifier = Modifier.fillMaxSize()) {
            when (activeSubTab) {
                SettingsSubTab.PROFILE -> {
                    ProfileSubScreen(
                        settings = settings,
                        userProfile = userProfile,
                        isLoggedIn = isLoggedIn,
                        isLoggingIn = isLoggingIn,
                        isRefreshingProfile = isRefreshingProfile,
                        favoritesCount = favoritesCount,
                        watchedCount = watchedCount,
                        loginInput = loginInput,
                        passwordInput = passwordInput,
                        onLoginInputChange = { loginInput = it },
                        onPasswordInputChange = { passwordInput = it },
                        onSubmitLogin = {
                            focusManager.clearFocus()
                            onLoginRuTracker(loginInput.trim(), passwordInput)
                        },
                        onOpenBrowserLogin = {
                            focusManager.clearFocus()
                            onOpenBrowserLogin()
                        },
                        onRefreshProfile = onRefreshProfile,
                        onLogout = {
                            focusManager.clearFocus()
                            passwordInput = ""
                            onLogoutRuTracker()
                        }
                    )
                }

                SettingsSubTab.STREAMING -> {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        BentoCard(
                            modifier = Modifier.weight(1.25f).fillMaxHeight(),
                            title = "Потоковый торрент-движок",
                            subtitle = "Оптимизировано для 8 ГБ накопителя Xiaomi Mi Box S 2nd Gen",
                            accentColor = CinemaColors.Crimson
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvActionButton(
                                    text = "Встроенный (libtorrent)",
                                    isSelected = settings.streamEngineMode == StreamEngineMode.BUILT_IN,
                                    onClick = { onUpdateSettings { it.copy(streamEngineMode = StreamEngineMode.BUILT_IN) } }
                                )
                                TvActionButton(
                                    text = "TorrServer (стрим в ОЗУ)",
                                    isSelected = settings.streamEngineMode == StreamEngineMode.TORRSERVER,
                                    onClick = { onUpdateSettings { it.copy(streamEngineMode = StreamEngineMode.TORRSERVER) } }
                                )
                            }

                            Spacer(Modifier.height(16.dp))
                            if (settings.streamEngineMode == StreamEngineMode.BUILT_IN) {
                                Text(
                                    text = "Лимит временного кэша на накопителе:",
                                    color = CinemaColors.TextSecondary,
                                    fontSize = 12.5.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(768 to "768 МБ", 1536 to "1.5 ГБ (Рекомендуется)", 3072 to "3 ГБ").forEach { (mb, title) ->
                                        TvActionButton(
                                            text = title,
                                            isSelected = settings.maxCacheSizeMb == mb,
                                            compact = true,
                                            onClick = { onUpdateSettings { it.copy(maxCacheSizeMb = mb) } }
                                        )
                                    }
                                }

                                Spacer(Modifier.height(14.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TvActionButton(
                                        text = if (settings.deleteCacheOnExit) "Автоочистка кэша: ВКЛ" else "Автоочистка кэша: ВЫКЛ",
                                        isSelected = settings.deleteCacheOnExit,
                                        compact = true,
                                        onClick = { onUpdateSettings { it.copy(deleteCacheOnExit = !it.deleteCacheOnExit) } }
                                    )
                                    TvActionButton(
                                        text = "Очистить сейчас ($cacheSizeFormatted)",
                                        icon = Icons.Default.Delete,
                                        compact = true,
                                        onClick = onClearCache
                                    )
                                }

                                Spacer(Modifier.height(12.dp))
                                TvActionButton(
                                    text = if (settings.preferDirectTorrentInterface) {
                                        "Торренты напрямую мимо VPN (Wi-Fi / LAN): ВКЛ"
                                    } else {
                                        "Торренты напрямую мимо VPN (Wi-Fi / LAN): ВЫКЛ"
                                    },
                                    isSelected = settings.preferDirectTorrentInterface,
                                    compact = true,
                                    onClick = {
                                        onUpdateSettings { it.copy(preferDirectTorrentInterface = !it.preferDirectTorrentInterface) }
                                    }
                                )
                            } else {
                                Text(
                                    text = "Адрес локального или домашнего TorrServer MatriX:",
                                    color = CinemaColors.TextSecondary,
                                    fontSize = 12.5.sp
                                )
                                Spacer(Modifier.height(10.dp))
                                TvSettingsTextField(
                                    value = torrUrlInput,
                                    onValueChange = { torrUrlInput = it },
                                    label = "URL сервера (например http://127.0.0.1:8090)",
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(12.dp))
                                TvActionButton(
                                    text = "Сохранить и проверить связь",
                                    icon = Icons.Default.CheckCircle,
                                    isPrimary = true,
                                    onClick = {
                                        focusManager.clearFocus()
                                        onUpdateSettings { it.copy(torrServerUrl = torrUrlInput.trim()) }
                                        onTestTorrServer()
                                    }
                                )
                            }
                        }

                        BentoCard(
                            modifier = Modifier.weight(0.95f).fillMaxHeight(),
                            title = "Видеоплеер",
                            subtitle = "Выбор основного способа воспроизведения",
                            accentColor = CinemaColors.Gold
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvActionButton(
                                    text = "Встроенный ТВ-плеер (ExoPlayer)",
                                    isSelected = settings.playerPreference == PlayerPreference.BUILT_IN,
                                    onClick = { onUpdateSettings { it.copy(playerPreference = PlayerPreference.BUILT_IN) } },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                TvActionButton(
                                    text = "Внешний плеер (Vimu / VLC / MX)",
                                    isSelected = settings.playerPreference == PlayerPreference.EXTERNAL,
                                    onClick = { onUpdateSettings { it.copy(playerPreference = PlayerPreference.EXTERNAL) } },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = "• Встроенный плеер поддерживает переключение аудиодорожек, субтитров, серий и автосохранение позиции просмотра.\n• Внешний плеер удобен для аппаратного вывода Dolby Vision и DTS на ресивер (фоновый сервис удерживает торрент-поток активным).",
                                color = CinemaColors.TextMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }

                SettingsSubTab.NETWORK -> {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        BentoCard(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            title = "Зеркало RuTracker и Cloudflare",
                            subtitle = "Адрес форума и ручное подтверждение браузера",
                            accentColor = CinemaColors.IceBlue
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "https://rutracker.org",
                                    "https://rutracker.net",
                                    "https://rutracker.nl"
                                ).forEach { mirror ->
                                    TvActionButton(
                                        text = mirror.removePrefix("https://"),
                                        isSelected = settings.normalizedBaseUrl.equals(mirror, ignoreCase = true),
                                        compact = true,
                                        onClick = {
                                            customMirrorInput = mirror
                                            onUpdateSettings { it.copy(baseUrl = mirror) }
                                            onReloadCatalog()
                                        }
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TvSettingsTextField(
                                    value = customMirrorInput,
                                    onValueChange = { customMirrorInput = it },
                                    label = "Свой адрес зеркала",
                                    modifier = Modifier.weight(1f)
                                )
                                TvActionButton(
                                    text = "Применить",
                                    compact = true,
                                    onClick = {
                                        focusManager.clearFocus()
                                        onUpdateSettings { it.copy(baseUrl = customMirrorInput.trim()) }
                                        onReloadCatalog()
                                    }
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            TvActionButton(
                                text = "Открыть форум во встроенном браузере",
                                icon = Icons.Default.Language,
                                onClick = onOpenBrowserVerify
                            )
                        }

                        BentoCard(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            title = "Прокси только для парсера",
                            subtitle = "Если используется прокси — сами торренты качаются напрямую на 100% скорости",
                            accentColor = CinemaColors.Violet
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ProxyType.entries.forEach { pt ->
                                    val shortName = when (pt) {
                                        ProxyType.NONE -> "Прямое / VPN"
                                        ProxyType.SOCKS5 -> "SOCKS5"
                                        ProxyType.HTTP -> "HTTP"
                                    }
                                    TvActionButton(
                                        text = shortName,
                                        isSelected = settings.proxyType == pt,
                                        compact = true,
                                        onClick = { onUpdateSettings { it.copy(proxyType = pt) } }
                                    )
                                }
                            }

                            if (settings.proxyType != ProxyType.NONE) {
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TvSettingsTextField(
                                        value = proxyHostInput,
                                        onValueChange = { proxyHostInput = it },
                                        label = "IP / Хост прокси",
                                        modifier = Modifier.weight(1f)
                                    )
                                    TvSettingsTextField(
                                        value = proxyPortInput,
                                        onValueChange = { proxyPortInput = it },
                                        label = "Порт",
                                        modifier = Modifier.width(110.dp)
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                TvActionButton(
                                    text = "Сохранить прокси и обновить каталог",
                                    isPrimary = true,
                                    onClick = {
                                        focusManager.clearFocus()
                                        onUpdateSettings {
                                            it.copy(
                                                proxyHost = proxyHostInput.trim(),
                                                proxyPort = proxyPortInput.toIntOrNull() ?: 1080
                                            )
                                        }
                                        onReloadCatalog()
                                    }
                                )
                            } else {
                                Spacer(Modifier.height(16.dp))
                                Text(
                                    text = "Активно прямое подключение (либо системный VPN на приставке/роутере).",
                                    color = CinemaColors.TextMuted,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    }
                }

                SettingsSubTab.REMOTE -> {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BentoCard(
                            modifier = Modifier.width(290.dp),
                            accentColor = CinemaColors.Gold
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (qrCodeBitmap != null) {
                                    Image(
                                        bitmap = qrCodeBitmap.asImageBitmap(),
                                        contentDescription = phoneRemoteUrl,
                                        modifier = Modifier
                                            .size(210.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(Color.White)
                                            .padding(10.dp)
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                CinemaBadge(
                                    text = phoneRemoteUrl,
                                    backgroundColor = Color.White.copy(alpha = 0.08f),
                                    textColor = CinemaColors.IceBlue
                                )
                            }
                        }

                        BentoCard(
                            modifier = Modifier.weight(1f),
                            title = "Веб-пульт управления со смартфона",
                            subtitle = "Быстрый ввод текста и отправка фильмов по домашнему Wi-Fi",
                            accentColor = CinemaColors.Emerald
                        ) {
                            Text(
                                text = "Наведите камеру телефона на QR-код слева (телефон и Xiaomi Mi Box S должны быть в одной сети Wi-Fi):",
                                color = CinemaColors.TextPrimary,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "1. Мгновенный запуск на ТВ: вставьте на телефоне любую ссылку rutracker.org/forum/viewtopic.php?t=... или magnet-ссылку — она сразу откроется на экране телевизора.\n2. Быстрая авторизация: введите логин/пароль или готовую cookie bb_session без экранной клавиатуры ТВ.\n3. Удалённая настройка прокси, зеркала и адреса TorrServer.",
                                color = CinemaColors.TextSecondary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dedicated 2026 Bento Account Dashboard:
 * - When logged in: completely replaces login form with live RuTracker Profile Card, Avatar, Permanently Pinned Session badge, and 6 Bento stat tiles!
 * - When guest: displays clean spacious Sign-In Bento layout.
 */
@Composable
private fun ProfileSubScreen(
    settings: AppSettings,
    userProfile: RuTrackerUserProfile?,
    isLoggedIn: Boolean,
    isLoggingIn: Boolean,
    isRefreshingProfile: Boolean,
    favoritesCount: Int,
    watchedCount: Int,
    loginInput: String,
    passwordInput: String,
    onLoginInputChange: (String) -> Unit,
    onPasswordInputChange: (String) -> Unit,
    onSubmitLogin: () -> Unit,
    onOpenBrowserLogin: () -> Unit,
    onRefreshProfile: () -> Unit,
    onLogout: () -> Unit
) {
    if (isLoggedIn) {
        val displayName = userProfile?.username?.takeIf { it.isNotBlank() }
            ?: settings.rutrackerUsername.ifBlank { "Аккаунт RuTracker" }
        val initial = displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "R"

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Profile Identity Bento Card
            BentoCard(accentColor = CinemaColors.Emerald) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // User Avatar or Gradient Monogram
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(CinemaColors.Crimson, Color(0xFF7C3AED))
                                    )
                                )
                                .border(1.5.dp, CinemaColors.GlassStrokeBright, RoundedCornerShape(20.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            if (!userProfile?.avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = userProfile?.avatarUrl,
                                    contentDescription = displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Spacer(Modifier.width(18.dp))

                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = displayName,
                                    color = Color.White,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                CinemaBadge(
                                    text = userProfile?.role?.takeIf { it.isNotBlank() } ?: "Пользователь",
                                    backgroundColor = Color.White.copy(alpha = 0.09f),
                                    textColor = CinemaColors.Gold
                                )
                                if (!userProfile?.userId.isNullOrBlank()) {
                                    CinemaBadge(
                                        text = "ID #${userProfile?.userId}",
                                        backgroundColor = Color.White.copy(alpha = 0.06f),
                                        textColor = CinemaColors.TextSecondary
                                    )
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(CinemaColors.Emerald)
                                )
                                Text(
                                    text = "Сессия закреплена — повторный вход при запуске не требуется",
                                    color = CinemaColors.Emerald,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvActionButton(
                            text = if (isRefreshingProfile) "Обновление..." else "Обновить",
                            icon = Icons.Default.Refresh,
                            compact = true,
                            onClick = onRefreshProfile
                        )
                        TvActionButton(
                            text = "Выйти",
                            icon = Icons.AutoMirrored.Filled.Logout,
                            compact = true,
                            onClick = onLogout
                        )
                    }
                }
            }

            // 6 Bento Statistics Tiles (RuTracker Profile Stats + Cinema Activity)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                BentoStatTile(
                    label = "Стаж на трекере",
                    value = userProfile?.tenure?.takeIf { it.isNotBlank() } ?: "Активный участник",
                    hint = userProfile?.registeredDate?.takeIf { it.isNotBlank() }
                        ?.let { "Зарегистрирован: $it" } ?: "Профиль синхронизирован",
                    accentColor = CinemaColors.Gold,
                    modifier = Modifier.weight(1f)
                )
                BentoStatTile(
                    label = "Отдано / Аплоад",
                    value = userProfile?.uploaded?.takeIf { it.isNotBlank() } ?: "Freeleech активен",
                    hint = "Учёт рейтинга на трекере не ограничивает скачивание",
                    accentColor = CinemaColors.Emerald,
                    modifier = Modifier.weight(1f)
                )
                BentoStatTile(
                    label = "Скачано / Бонусы",
                    value = userProfile?.downloadedOrRare?.takeIf { it.isNotBlank() } ?: "Без лимитов",
                    hint = userProfile?.location?.takeIf { it.isNotBlank() }
                        ?.let { "Страна / Регион: $it" } ?: "Прямой P2P-доступ открыт",
                    accentColor = CinemaColors.IceBlue,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val cleanMsgCount = userProfile?.messagesCount?.takeIf { it.isNotBlank() } ?: "0"
                val msgValue = if (cleanMsgCount.any { it.isDigit() }) "$cleanMsgCount сообщ." else cleanMsgCount
                BentoStatTile(
                    label = "Сообщения и ЛС",
                    value = msgValue,
                    hint = userProfile?.pmStatus?.replace("✉", "")?.trim()?.ifBlank { "Личные сообщения активны" },
                    accentColor = CinemaColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                BentoStatTile(
                    label = "Доступные функции",
                    value = "Поиск + .torrent",
                    hint = "Глобальный поиск tracker.php и мгновенные .torrent файлы",
                    accentColor = CinemaColors.Violet,
                    modifier = Modifier.weight(1f)
                )
                BentoStatTile(
                    label = "Моя медиатека ТВ",
                    value = "$watchedCount просмотрено",
                    hint = "Сохранено в Избранном: $favoritesCount",
                    accentColor = CinemaColors.CrimsonBright,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    } else {
        // Guest Mode -> Clean Spacious 2-Column Sign-In Bento Grid
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            BentoCard(
                modifier = Modifier.weight(1.2f).fillMaxHeight(),
                title = "Вход в аккаунт RuTracker",
                subtitle = "Авторизуйтесь один раз — сессия закрепится автоматически для всех следующих запусков",
                accentColor = CinemaColors.Crimson
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TvSettingsTextField(
                        value = loginInput,
                        onValueChange = onLoginInputChange,
                        label = "Логин RuTracker",
                        imeAction = ImeAction.Next,
                        modifier = Modifier.weight(1f)
                    )
                    TvSettingsTextField(
                        value = passwordInput,
                        onValueChange = onPasswordInputChange,
                        label = "Пароль",
                        isPassword = true,
                        imeAction = ImeAction.Done,
                        onImeDone = onSubmitLogin,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvActionButton(
                        text = if (isLoggingIn) "Выполняется вход..." else "Войти по логину",
                        isPrimary = true,
                        onClick = onSubmitLogin
                    )
                    TvActionButton(
                        text = "Войти через окно браузера",
                        icon = Icons.Default.Language,
                        onClick = onOpenBrowserLogin
                    )
                }
            }

            BentoCard(
                modifier = Modifier.weight(0.85f).fillMaxHeight(),
                title = "Что даёт привязка профиля?",
                subtitle = "Сейчас активен гостевой режим (все подборки и Magnet работают)",
                accentColor = CinemaColors.Gold
            ) {
                Text(
                    text = "• Постоянная сессия: аккаунт надёжно сохраняется в памяти приставки и не сбрасывается после выключения.\n• Глобальный поиск по всей базе трекера (tracker.php).\n• Мгновенный запуск фильмов за 0.3 сек за счёт прямой загрузки .torrent-файлов.\n• Отображение вашей карточки профиля, стажа и статистики прямо в приложении.",
                    color = CinemaColors.TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp
                )
            }
        }
    }
}

@Composable
private fun TvSettingsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onImeDone: (() -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onImeDone?.invoke() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Color.White,
            unfocusedBorderColor = CinemaColors.GlassStrokeBright,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedLabelColor = CinemaColors.Gold,
            unfocusedLabelColor = CinemaColors.TextSecondary,
            focusedContainerColor = Color.White.copy(alpha = 0.05f),
            unfocusedContainerColor = Color.White.copy(alpha = 0.025f)
        ),
        modifier = modifier
    )
}
