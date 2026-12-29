package com.dlna.rucinema.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.ui.theme.CinemaColors
import kotlin.math.abs

/**
 * 2026 Spatial TV Pill Button:
 * - High-contrast Luminous White fill + Deep Obsidian Ink text on D-Pad focus (Apple TV+ / Google TV 2026 canon)
 * - Soft translucent glass at rest, glowing crimson accent for primary actions
 */
@Composable
fun TvActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    isPrimary: Boolean = false,
    isSelected: Boolean = false,
    compact: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.045f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "btnScale"
    )

    val bgColor by animateColorAsState(
        targetValue = when {
            isFocused -> CinemaColors.FocusFill
            isPrimary -> CinemaColors.Crimson
            isSelected -> Color.White.copy(alpha = 0.16f)
            else -> Color.White.copy(alpha = 0.07f)
        },
        label = "btnBg"
    )

    val contentColor by animateColorAsState(
        targetValue = when {
            isFocused -> CinemaColors.FocusInk
            isPrimary -> Color.White
            isSelected -> Color.White
            else -> CinemaColors.TextPrimary.copy(alpha = 0.90f)
        },
        label = "btnContent"
    )

    val borderColor = when {
        isFocused -> Color.White
        isPrimary -> CinemaColors.CrimsonBright.copy(alpha = 0.6f)
        isSelected -> Color.White.copy(alpha = 0.34f)
        else -> CinemaColors.GlassStroke
    }

    val shape = RoundedCornerShape(50) // Full modern pill capsule

    Surface(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = borderColor,
                shape = shape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        color = bgColor,
        shape = shape
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 13.dp else 18.dp,
                vertical = if (compact) 8.dp else 10.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(if (compact) 15.dp else 18.dp)
                )
                Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
            }
            Text(
                text = text,
                color = contentColor,
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                fontWeight = if (isFocused || isPrimary || isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isSelected && !isFocused && !isPrimary) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(CinemaColors.Gold)
                )
            }
        }
    }
}

/**
 * Ultra-clean borderless capsule item for the 2026 Floating Top Glass Navigation Dock.
 */
@Composable
fun GlassDockTab(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "dockScale"
    )

    val bg by animateColorAsState(
        targetValue = when {
            isFocused -> CinemaColors.FocusFill
            isSelected -> Color.White.copy(alpha = 0.15f)
            else -> Color.Transparent
        },
        label = "dockBg"
    )

    val fg by animateColorAsState(
        targetValue = when {
            isFocused -> CinemaColors.FocusInk
            isSelected -> Color.White
            else -> CinemaColors.TextSecondary
        },
        label = "dockFg"
    )

    Row(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = if (isSelected || isFocused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

/**
 * 2026 Bento Container Card with subtle inner glass specular rim.
 */
@Composable
fun BentoCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    accentColor: Color = CinemaColors.Gold,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        CinemaColors.SurfaceElevated.copy(alpha = 0.72f),
                        CinemaColors.Surface.copy(alpha = 0.92f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(CinemaColors.GlassStrokeBright, CinemaColors.GlassStroke)
                ),
                shape = shape
            )
            .padding(20.dp)
    ) {
        if (!title.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accentColor)
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = title,
                    color = CinemaColors.TextPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = CinemaColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(14.dp))
        }
        content()
    }
}

/**
 * Compact Bento metric tile for Account Profile statistics (Tenure, Uploaded, Role, Watched, etc.).
 */
@Composable
fun BentoStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    accentColor: Color = CinemaColors.IceBlue
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, CinemaColors.GlassStroke, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            text = label.uppercase(),
            color = CinemaColors.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            color = accentColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!hint.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = hint,
                color = CinemaColors.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun CinemaBadge(
    text: String,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    textColor: Color = Color.White
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(backgroundColor)
            .border(0.5.dp, Color.White.copy(alpha = 0.16f), shape)
            .padding(horizontal = 9.dp, vertical = 3.5.dp)
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.3.sp,
            maxLines = 1
        )
    }
}

/**
 * 2026 Spatial 2:3 Poster Card — frameless at rest, luminous white halo + spring lift on D-Pad focus.
 */
@Composable
fun TvPosterCard(
    item: ReleaseItem,
    onFocused: (ReleaseItem) -> Unit = {},
    onRequestPrefetch: (ReleaseItem) -> Unit,
    onClick: (ReleaseItem) -> Unit,
    width: Dp = 154.dp,
    height: Dp = 228.dp,
    shelfPadding: Dp = 0.dp,
    subtitleOverride: String? = null,
    watchProgress: Float? = null,
    episode: String? = null
) {
    val (origin, rememberOrigin) = rememberDetailsOrigin()
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.065f else 1.0f,
        animationSpec = androidx.compose.animation.core.tween(125),
        label = "cardScale"
    )

    LaunchedEffect(item.topicId) {
        kotlinx.coroutines.delay(110)
        onRequestPrefetch(item)
    }

    LaunchedEffect(isFocused) {
        if (isFocused) {
            onFocused(item)
        }
    }

    val shape = RoundedCornerShape(16.dp)
    val paletteGradient = remember(item.topicId) { posterFallbackBrush(item.cleanTitle) }

    Column(
        modifier = Modifier
            .testTag("poster_${item.topicId}")
            .width(width + shelfPadding * 2)
            .focusRequester(origin)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { rememberOrigin(); onClick(item) }
            )
            .padding(horizontal = shelfPadding)
            .padding(bottom = if (watchProgress != null || episode != null) 14.dp else 0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(shape)
                .background(paletteGradient)
                .border(
                    BorderStroke(
                        width = if (isFocused) 2.5.dp else 0.8.dp,
                        color = if (isFocused) CinemaColors.FocusBorder else Color.White.copy(alpha = 0.08f)
                    ),
                    shape = shape
                )
        ) {
            // Generative minimal backdrop while poster loads
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = if (item.isSeries) Icons.Default.Tv else Icons.Default.Movie,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.22f),
                    modifier = Modifier.size(38.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = item.cleanTitle,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!item.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.posterUrl,
                    contentDescription = item.cleanTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Smooth atmospheric top & bottom glass scrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.30f),
                            0.35f to Color.Transparent,
                            0.65f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.86f)
                        )
                    )
            )

            // Top Frosted Glass Micro-Badges
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val is4k = item.qualityBadge.contains("4K")
                CinemaBadge(
                    text = item.qualityBadge,
                    backgroundColor = if (is4k) CinemaColors.Gold else CinemaColors.GlassPill,
                    textColor = if (is4k) CinemaColors.FocusInk else Color.White
                )

                val rating = item.ratingKp ?: item.ratingImdb
                if (rating != null) {
                    CinemaBadge(
                        text = "★ $rating",
                        backgroundColor = CinemaColors.GlassPill,
                        textColor = CinemaColors.Gold
                    )
                }
            }

            // Bottom subtle metadata bar inside card
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                if (!episode.isNullOrBlank()) {
                    Text(episode, color = Color.White, fontWeight = FontWeight.Bold,
                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (watchProgress != null) {
                    Spacer(Modifier.height(6.dp))
                    WatchBar(watchProgress)
                } else if (item.audioBadge != null) {
                    Text(
                        text = item.audioBadge,
                        color = CinemaColors.IceBlue,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (watchProgress == null) Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "● ${item.seeders}",
                        color = CinemaColors.Emerald,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (item.sizeText.isNotBlank()) {
                        Text(
                            text = item.sizeText,
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 10.5.sp
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = item.cleanTitle,
            color = if (isFocused) Color.White else CinemaColors.TextPrimary.copy(alpha = 0.92f),
            fontSize = 12.5.sp,
            fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        val sub = subtitleOverride
            ?: listOfNotNull(
                item.year,
                item.seasonEpisodeInfo ?: item.genres?.substringBefore(',')
            ).joinToString(" • ")
        if (sub.isNotBlank()) {
            Text(
                text = sub,
                color = if (isFocused) CinemaColors.Gold else CinemaColors.TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun posterFallbackBrush(title: String): Brush {
    val palettes = listOf(
        listOf(Color(0xFF17153B), Color(0xFF2E236C), Color(0xFF090C15)),
        listOf(Color(0xFF2D132C), Color(0xFF510A32), Color(0xFF090C15)),
        listOf(Color(0xFF3B0D11), Color(0xFF6A1019), Color(0xFF090C15)),
        listOf(Color(0xFF0A2647), Color(0xFF144272), Color(0xFF090C15)),
        listOf(Color(0xFF0B3930), Color(0xFF115E59), Color(0xFF090C15)),
        listOf(Color(0xFF33200A), Color(0xFF5C3D14), Color(0xFF090C15))
    )
    val chosen = palettes[abs(title.hashCode()) % palettes.size]
    return Brush.linearGradient(chosen)
}
