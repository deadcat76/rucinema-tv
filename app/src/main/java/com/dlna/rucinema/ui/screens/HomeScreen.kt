package com.dlna.rucinema.ui.screens

import com.dlna.rucinema.data.fraction
import com.dlna.rucinema.data.progressLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.focusRequester
import com.dlna.rucinema.ui.components.rememberDetailsOrigin
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dlna.rucinema.data.model.CinemaCollection
import com.dlna.rucinema.data.model.ForumCategory
import com.dlna.rucinema.data.model.ForumSection
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.WatchHistoryItem
import com.dlna.rucinema.ui.components.BentoCard
import com.dlna.rucinema.ui.components.CinemaBadge
import com.dlna.rucinema.ui.components.TvActionButton
import com.dlna.rucinema.ui.components.TvPosterCard
import com.dlna.rucinema.ui.theme.CinemaColors

data class CollectionShelfState(
    val collection: CinemaCollection,
    val items: List<ReleaseItem> = emptyList(),
    val isLoading: Boolean = true
)

@Composable
fun CinemaShelvesScreen(
    shelves: List<CollectionShelfState>,
    history: List<WatchHistoryItem>,
    errorMessage: String?,
    isGlobalLoading: Boolean,
    qualityFilter: String?,
    onQualityFilterChange: ((String?) -> Unit)? = null,
    onRequestPrefetch: (ReleaseItem) -> Unit,
    onOpenDetails: (ReleaseItem) -> Unit,
    onQuickPlay: (ReleaseItem) -> Unit,
    onRetry: () -> Unit,
    onOpenBrowserVerify: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val highlighted = remember(qualityFilter) { mutableStateOf<ReleaseItem?>(null) }
    val onItemFocused: (ReleaseItem) -> Unit = remember(highlighted) { { highlighted.value = it } }
    val visibleShelves = remember(shelves, qualityFilter) {
        if (qualityFilter == null) shelves else shelves.map { shelf ->
            shelf.copy(items = shelf.items.filter { it.matchesFilter(qualityFilter) })
        }
    }
    val allShelvesDoneAndEmpty = !isGlobalLoading && shelves.all { it.items.isEmpty() && !it.isLoading }
    if ((history.isEmpty() || qualityFilter != null) && ((errorMessage != null && shelves.all { it.items.isEmpty() && !it.isLoading }) || allShelvesDoneAndEmpty)) {
        val displayError = errorMessage
            ?: "Разделы форума вернули пустой список раздач. Возможно, требуется проверка браузера Cloudflare или настройка прокси."
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            BentoCard(
                modifier = Modifier
                    .width(680.dp)
                    .padding(horizontal = 24.dp),
                title = "Нет доступа к разделам RuTracker",
                subtitle = "Подключение требует проверки браузера или настройки обхода блокировок",
                accentColor = CinemaColors.Crimson
            ) {
                Text(
                    text = displayError,
                    color = CinemaColors.Gold,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Откройте встроенное окно браузера для подтверждения Cloudflare / входа в аккаунт, либо настройте зеркало и прокси.",
                    color = CinemaColors.TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvActionButton(
                        text = "Открыть в браузере",
                        icon = Icons.Default.Language,
                        isPrimary = true,
                        onClick = onOpenBrowserVerify
                    )
                    TvActionButton(
                        text = "Повторить",
                        icon = Icons.Default.Refresh,
                        onClick = onRetry
                    )
                    TvActionButton(
                        text = "Профиль и настройки",
                        icon = Icons.Default.Settings,
                        onClick = onOpenSettings
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // 2026 Ambient Cinema Showcase Stage
        item(key = "hero_banner") {
            val hero = highlighted.value ?: visibleShelves.firstNotNullOfOrNull { it.items.firstOrNull() }
            if (hero != null) {
                HeroSpotlightBanner(
                    item = hero,
                    resume = history.firstOrNull { it.release.topicId == hero.topicId },
                    onPlayClick = { onQuickPlay(hero) },
                    onDetailsClick = { onOpenDetails(hero) }
                )
            } else if (isGlobalLoading) {
                ShimmerHeroPlaceholder()
            } else if (qualityFilter != null) {
                Text("Нет релизов по этому фильтру. Выберите другой фильтр.",
                    modifier = Modifier.padding(horizontal = 32.dp), color = CinemaColors.TextSecondary)
            }
        }

        // Optional Segmented Filter Pills (Movies / Series tabs)
        if (onQualityFilterChange != null) {
            item(key = "quality_filters") {
                val filters = listOf(
                    null to "Все релизы",
                    "4K" to "4K UHD & HDR",
                    "1080" to "Full HD 1080p",
                    "Дубляж" to "Дубляж"
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filters) { (key, label) ->
                        TvActionButton(
                            text = label,
                            isSelected = qualityFilter == key,
                            compact = true,
                            onClick = { onQualityFilterChange(key) }
                        )
                    }
                }
            }
        }

        // Continue Watching Shelf ("Продолжить просмотр")
        if (history.isNotEmpty() && qualityFilter == null) {
            item(key = "continue_watching") {
                Column {
                    ModernShelfHeader(
                        title = "Продолжить просмотр",
                        subtitle = "Нажмите OK, чтобы продолжить",
                        count = history.size,
                        accentColor = CinemaColors.Crimson
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 26.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(history, key = { "hist_${it.release.topicId}" }) { h ->
                            val label = when {
                                h.positionMs == 0L -> "Следующая серия"
                                else -> h.progressLabel()
                            }
                            TvPosterCard(
                                shelfPadding = 6.dp,
                                item = h.release,
                                onFocused = onItemFocused,
                                onRequestPrefetch = onRequestPrefetch,
                                onClick = onQuickPlay,
                                subtitleOverride = label,
                                watchProgress = h.fraction,
                                episode = h.lastFileName.takeIf { h.release.isSeries || it.startsWith("Сезон ") || it.startsWith("Серия ") }
                            )
                        }
                    }
                }
            }
        }

        if (allShelvesDoneAndEmpty) {
            item(key = "catalog_retry") {
                Row(Modifier.padding(horizontal = 32.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvActionButton(text = "Обновить каталог", icon = Icons.Default.Refresh, onClick = onRetry)
                    TvActionButton(text = "Открыть в браузере", icon = Icons.Default.Language, onClick = onOpenBrowserVerify)
                }
            }
        }

        // Curated Cinema & Series Shelves
        items(visibleShelves, key = { it.collection.id }) { shelf ->
            val filteredItems = shelf.items
            if (filteredItems.isNotEmpty() || shelf.isLoading) {
                Column {
                    val accent = when {
                        shelf.collection.badge.contains("4K") -> CinemaColors.Gold
                        shelf.collection.badge.contains("СЕРИАЛ") -> CinemaColors.Violet
                        else -> CinemaColors.IceBlue
                    }
                    ModernShelfHeader(
                        title = shelf.collection.title,
                        subtitle = shelf.collection.subtitle,
                        count = filteredItems.size.takeIf { it > 0 },
                        accentColor = accent
                    )
                    Spacer(Modifier.height(12.dp))

                    if (filteredItems.isEmpty() && shelf.isLoading) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 32.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(6) {
                                Box(
                                    modifier = Modifier
                                        .width(154.dp)
                                        .height(228.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color.White.copy(alpha = 0.04f))
                                        .border(1.dp, CinemaColors.GlassStroke, RoundedCornerShape(16.dp))
                                )
                            }
                        }
                    } else {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 26.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(filteredItems, key = { "${shelf.collection.id}_${it.topicId}" }) { item ->
                                TvPosterCard(
                                    shelfPadding = 6.dp,
                                    item = item,
                                    onFocused = onItemFocused,
                                    onRequestPrefetch = onRequestPrefetch,
                                    onClick = onOpenDetails
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModernShelfHeader(
    title: String,
    subtitle: String,
    count: Int?,
    accentColor: Color
) {
    Row(
        modifier = Modifier.padding(horizontal = 32.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accentColor)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            color = CinemaColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.07f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = count.toString(),
                    color = CinemaColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = subtitle,
            color = CinemaColors.TextMuted,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ShimmerHeroPlaceholder() {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp)
            .height(236.dp)
            .clip(shape)
            .background(CinemaColors.Surface)
            .border(1.dp, CinemaColors.GlassStroke, shape),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                color = CinemaColors.Crimson,
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.5.dp
            )
            Spacer(Modifier.width(14.dp))
            Text(
                text = "Синхронизация кинозала с RuTracker...",
                color = CinemaColors.TextSecondary,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun HeroSpotlightBanner(
    item: ReleaseItem,
    resume: WatchHistoryItem?,
    onPlayClick: () -> Unit,
    onDetailsClick: () -> Unit
) {
    val (origin, rememberOrigin) = rememberDetailsOrigin()
    val shape = RoundedCornerShape(26.dp)
    val auraBrush = remember(item.topicId) { CinemaColors.ambientAura(item.cleanTitle.hashCode()) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp)
            .height(242.dp)
            .clip(shape)
            .background(CinemaColors.Surface)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(CinemaColors.GlassStrokeBright, CinemaColors.GlassStroke)
                ),
                shape = shape
            )
    ) {
        // Ambient Color Aura behind Hero stage
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(auraBrush)
        )

        // Right-side Cinematic Artwork
        if (!item.posterUrl.isNullOrBlank()) {
            AsyncImage(
                model = item.posterUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxWidth(0.45f)
                    .fillMaxHeight()
            )
        }

        // Multi-stop smooth atmospheric cinema vignette
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color(0xFF080C15),
                        0.50f to Color(0xF5080C15),
                        0.76f to Color(0xB8080C15),
                        1.0f to Color(0x38080C15)
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxWidth(0.72f)
                .fillMaxHeight()
                .padding(horizontal = 28.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                // Frosted Glass Metadata Pills
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val is4k = item.qualityBadge.contains("4K")
                    CinemaBadge(
                        text = item.qualityBadge,
                        backgroundColor = if (is4k) CinemaColors.Gold else CinemaColors.Crimson,
                        textColor = if (is4k) CinemaColors.FocusInk else Color.White
                    )
                    item.audioBadge?.let { audio ->
                        CinemaBadge(
                            text = audio,
                            backgroundColor = Color.White.copy(alpha = 0.09f),
                            textColor = CinemaColors.IceBlue
                        )
                    }
                    CinemaBadge(
                        text = "● ${item.seeders} сидов",
                        backgroundColor = Color(0x2634D399),
                        textColor = CinemaColors.Emerald
                    )
                    if (item.sizeText.isNotBlank()) {
                        CinemaBadge(
                            text = item.sizeText,
                            backgroundColor = Color.White.copy(alpha = 0.07f),
                            textColor = CinemaColors.TextPrimary
                        )
                    }
                    item.ratingKp?.let { kp ->
                        CinemaBadge(
                            text = "★ КП $kp",
                            backgroundColor = Color(0x29FBBF24),
                            textColor = CinemaColors.Gold
                        )
                    }
                    item.ratingImdb?.let { imdb ->
                        CinemaBadge(
                            text = "IMDb $imdb",
                            backgroundColor = Color(0x29FBBF24),
                            textColor = CinemaColors.Gold
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = item.cleanTitle,
                    color = Color.White,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val metaLine = listOfNotNull(
                    item.originalTitle,
                    item.year,
                    item.countries,
                    item.genres,
                    item.seasonEpisodeInfo
                ).joinToString("  •  ")

                if (metaLine.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = metaLine,
                        color = CinemaColors.TextSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!item.director.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Режиссёр: ${item.director}",
                        color = CinemaColors.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvActionButton(
                    text = when (resume?.positionMs) {
                        null -> "Смотреть поток"
                        0L -> "Следующая серия"
                        else -> "Продолжить"
                    },
                    icon = Icons.Default.PlayArrow,
                    isPrimary = true,
                    onClick = onPlayClick
                )
                TvActionButton(
                    text = if (item.isSeries) "О сериале и выбор серии" else "Подробнее о раздаче",
                    icon = Icons.Default.Info,
                    modifier = Modifier.focusRequester(origin),
                onClick = { rememberOrigin(); onDetailsClick() }
                )
            }
        }
    }
}

/**
 * 2026 Spatial Split-View Browser for RuTracker forum categories parsed from index.php.
 */
@Composable
fun ForumIndexBrowserScreen(
    categories: List<ForumCategory>,
    selectedSection: ForumSection?,
    sectionItems: List<ReleaseItem>,
    isLoadingSection: Boolean,
    onSelectSection: (ForumSection) -> Unit,
    onRequestPrefetch: (ReleaseItem) -> Unit,
    onOpenDetails: (ReleaseItem) -> Unit
) {
    val cinemaCategories = remember(categories) {
        categories.filter { cat ->
            val lower = cat.title.lowercase()
            lower.contains("кино") || lower.contains("видео") || lower.contains("сериал") ||
                lower.contains("мульт") || lower.contains("аниме") || lower.contains("документал") ||
                lower.contains("юмор") || lower.contains("спорт")
        }.ifEmpty { categories }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Left Glass Sidebar
        BentoCard(
            modifier = Modifier
                .width(310.dp)
                .fillMaxHeight()
                .padding(bottom = 18.dp),
            title = "Каталог разделов",
            subtitle = "Живая структура index.php",
            accentColor = CinemaColors.IceBlue
        ) {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                cinemaCategories.forEach { cat ->
                    item(key = "cat_${cat.id}") {
                        Text(
                            text = cat.title.uppercase(),
                            color = CinemaColors.TextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp,
                            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                        )
                    }
                    items(cat.sections, key = { "sec_${cat.id}_${it.forumId}" }) { sec ->
                        TvActionButton(
                            text = if (sec.isSubforum) "↳ ${sec.title}" else sec.title,
                            icon = Icons.Default.Folder,
                            isSelected = selectedSection?.forumId == sec.forumId,
                            compact = true,
                            onClick = { onSelectSection(sec) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // Right Content Grid
        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            when {
                isLoadingSection -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                color = CinemaColors.Crimson,
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "Открываем «${selectedSection?.title.orEmpty()}»...",
                                color = CinemaColors.TextSecondary
                            )
                        }
                    }
                }
                sectionItems.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (selectedSection == null) {
                                "Выберите раздел слева для просмотра раздач"
                            } else {
                                "В этом разделе нет активных видео-раздач (выберите подраздел)"
                            },
                            color = CinemaColors.TextSecondary,
                            fontSize = 14.5.sp
                        )
                    }
                }
                else -> {
                    Column(Modifier.fillMaxSize()) {
                        ModernShelfHeader(
                            title = selectedSection?.title.orEmpty(),
                            subtitle = "Отсортировано по количеству сидов",
                            count = sectionItems.size,
                            accentColor = CinemaColors.Gold
                        )
                        Spacer(Modifier.height(14.dp))
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 154.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(bottom = 36.dp)
                        ) {
                            items(sectionItems, key = { it.topicId }) { item ->
                                TvPosterCard(
                                    item = item,
                                    onRequestPrefetch = onRequestPrefetch,
                                    onClick = onOpenDetails
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SearchScreen(
    query: String,
    results: List<ReleaseItem>,
    isSearching: Boolean,
    isLoggedIn: Boolean,
    onQueryChange: (String) -> Unit,
    onExecuteSearch: (String) -> Unit,
    onRequestPrefetch: (ReleaseItem) -> Unit,
    onOpenDetails: (ReleaseItem) -> Unit
) {
    val focusManager = LocalFocusManager.current
    val quickTags = remember {
        listOf("2025", "2024", "2160p HDR", "Дюна", "Интерстеллар", "Оппенгеймер", "Сёгун", "Фоллаут", "Аниме 1080p")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 4.dp)
    ) {
        BentoCard(accentColor = CinemaColors.IceBlue) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = {
                        Text(
                            "Фильм, сериал, режиссёр или ID раздачи RuTracker...",
                            color = CinemaColors.TextMuted,
                            fontSize = 13.5.sp
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = CinemaColors.GlassStrokeBright,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedContainerColor = Color.White.copy(alpha = 0.05f),
                        unfocusedContainerColor = Color.White.copy(alpha = 0.03f)
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            onExecuteSearch(query)
                        }
                    )
                )

                TvActionButton(
                    text = "Найти",
                    icon = Icons.Default.Search,
                    isPrimary = true,
                    onClick = {
                        focusManager.clearFocus()
                        onExecuteSearch(query)
                    }
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CinemaBadge(
                    text = if (isLoggedIn) "● ПОЛНЫЙ ПОИСК TRACKER.PHP" else "ГОСТЕВОЙ ПОИСК ПО ПОДБОРКАМ",
                    backgroundColor = if (isLoggedIn) Color(0x2634D399) else Color(0x2638BDF8),
                    textColor = if (isLoggedIn) CinemaColors.Emerald else CinemaColors.IceBlue
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(quickTags) { tag ->
                        TvActionButton(
                            text = tag,
                            compact = true,
                            onClick = {
                                onQueryChange(tag)
                                onExecuteSearch(tag)
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        when {
            isSearching -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CinemaColors.Crimson)
                }
            }
            results.isEmpty() && query.isNotBlank() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Ничего не найдено по запросу «$query»",
                        color = CinemaColors.TextSecondary,
                        fontSize = 15.sp
                    )
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 154.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(bottom = 36.dp)
                ) {
                    items(results, key = { it.topicId }) { item ->
                        TvPosterCard(
                            item = item,
                            onRequestPrefetch = onRequestPrefetch,
                            onClick = onOpenDetails
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FavoritesScreen(
    favorites: List<ReleaseItem>,
    history: List<WatchHistoryItem>,
    onRequestPrefetch: (ReleaseItem) -> Unit,
    onOpenDetails: (ReleaseItem) -> Unit
) {
    var showHistoryTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 4.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvActionButton(
                text = "Избранное (${favorites.size})",
                icon = Icons.Default.Bookmark,
                isSelected = !showHistoryTab,
                onClick = { showHistoryTab = false }
            )
            TvActionButton(
                text = "История просмотров (${history.size})",
                icon = Icons.Default.History,
                isSelected = showHistoryTab,
                onClick = { showHistoryTab = true }
            )
        }

        Spacer(Modifier.height(18.dp))
        val list = if (showHistoryTab) history.map { it.release } else favorites
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (showHistoryTab) {
                        "История просмотров пока пуста"
                    } else {
                        "Сохраняйте фильмы и сериалы в Избранное кнопкой на карточке раздачи"
                    },
                    color = CinemaColors.TextSecondary,
                    fontSize = 15.sp
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 154.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 36.dp)
            ) {
                items(list, key = { it.topicId }) { item ->
                    val entry = if (showHistoryTab) history.firstOrNull { it.release.topicId == item.topicId } else null
                    TvPosterCard(
                        item = item,
                        watchProgress = entry?.fraction,
                        episode = entry?.lastFileName?.takeIf { item.isSeries },
                        subtitleOverride = entry?.progressLabel(),
                        onRequestPrefetch = onRequestPrefetch,
                        onClick = onOpenDetails
                    )
                }
            }
        }
    }
}
