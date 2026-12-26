package com.dlna.rucinema.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlna.rucinema.ui.components.BentoCard
import com.dlna.rucinema.ui.components.CinemaBadge
import com.dlna.rucinema.ui.theme.CinemaColors

@Composable
internal fun PhoneRemotePanel(
    phoneRemoteStatus: String,
    qrCodeBitmap: Bitmap?,
    onRemoteVisible: (Boolean) -> Unit
) {
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
        onRemoteVisible(true)
        onStopOrDispose { onRemoteVisible(false) }
    }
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
                        contentDescription = phoneRemoteStatus,
                        modifier = Modifier
                            .size(210.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White)
                            .padding(10.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                CinemaBadge(
                    text = phoneRemoteStatus,
                    backgroundColor = Color.White.copy(alpha = 0.08f),
                    textColor = CinemaColors.IceBlue
                )
            }
        }

        BentoCard(
            modifier = Modifier.weight(1f),
            title = "Веб-пульт управления со смартфона",
            subtitle = "Пульт работает, пока открыта эта вкладка. При повторном входе отсканируйте новый код.",
            accentColor = CinemaColors.Emerald
        ) {
            Text(
                text = "Сканируйте код только в доверенной сети Wi-Fi. HTTP не шифрует данные. Не передавайте код другим людям.",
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
