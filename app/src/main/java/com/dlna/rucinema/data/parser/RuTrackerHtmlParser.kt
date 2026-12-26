package com.dlna.rucinema.data.parser

import com.dlna.rucinema.data.CollectionCurator
import com.dlna.rucinema.data.model.CinemaCollection
import com.dlna.rucinema.data.model.ContentType
import com.dlna.rucinema.data.model.ForumCategory
import com.dlna.rucinema.data.model.ForumPageResult
import com.dlna.rucinema.data.model.ForumSection
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.data.model.TopicDetails
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

object RuTrackerHtmlParser {

    private val forumIdRegex = Regex("""[?&]f=(\d+)""")
    private val topicIdRegex = Regex("""[?&]t=(\d+)""")
    private val btihRegex = Regex("""xt=urn:btih:([A-Za-z0-9]{32,40})""", RegexOption.IGNORE_CASE)
    private val kpRatingRegex = Regex("""(?:Кинопоиск|КП|Kinopoisk)[^0-9]{0,20}(\d\.\d{1,2})""", RegexOption.IGNORE_CASE)
    private val imdbRatingRegex = Regex("""IMDb[^0-9]{0,20}(\d\.\d{1,2})""", RegexOption.IGNORE_CASE)

    /**
     * Curated RuTracker HD & 4K UHD (.mkv H.264/HEVC) subforum IDs — intentionally avoids legacy SD/XviD AVI boards
     * so Xiaomi Mi Box S and Android TV hardware decoders play crisp HD/4K streams without XviD packed B-frame artifacts.
     */
    val defaultCollections: List<CinemaCollection>
        get() = defaultCollections()

    fun defaultCollections(
        referenceYear: Int = CollectionCurator.resolveReferenceYear()
    ): List<CinemaCollection> = listOf(
        CinemaCollection(
            id = CollectionCurator.HOT_NEW_MOVIES_ID,
            title = "Горячие новинки кино HD",
            subtitle = CollectionCurator.hotNewMoviesSubtitle(referenceYear),
            badge = "НОВИНКИ HD",
            contentType = ContentType.MOVIES,
            forumIds = listOf("313", "1457", "312", "1940")
        ),
        CinemaCollection(
            id = "uhd_4k_cinema",
            title = "Домашний кинозал 4K UHD & HDR",
            subtitle = "Максимальное качество 2160p, HDR10 и Dolby Vision для ТВ",
            badge = "4K HDR",
            contentType = ContentType.MOVIES,
            forumIds = listOf("1457", "1940", "271", "718")
        ),
        CinemaCollection(
            id = "foreign_hd_movies",
            title = "Популярное зарубежное кино HD",
            subtitle = "Топ-раздачи мирового кино в 1080p / Blu-Ray (.mkv)",
            badge = "КИНО HD",
            contentType = ContentType.MOVIES,
            forumIds = listOf("313", "2339")
        ),
        CinemaCollection(
            id = "russian_movies",
            title = "Наше кино HD & 4K",
            subtitle = "Российские фильмы в высоком разрешении (HD / UHD Video)",
            badge = "НАШЕ КИНО",
            contentType = ContentType.MOVIES,
            forumIds = listOf("312", "1940", "22")
        ),
        CinemaCollection(
            id = "foreign_series",
            title = "Популярные зарубежные сериалы HD",
            subtitle = "Новинки и хиты зарубежных сериалов в 1080p / 4K с выбором серий",
            badge = "СЕРИАЛЫ HD",
            contentType = ContentType.SERIES,
            forumIds = listOf("1803", "2366", "1171", "119")
        ),
        CinemaCollection(
            id = "russian_series",
            title = "Русские сериалы HD & 4K",
            subtitle = "Отечественные многосерийные премьеры в HD и UHD",
            badge = "СЕРИАЛЫ РФ",
            contentType = ContentType.SERIES,
            forumIds = listOf("81", "812")
        ),
        CinemaCollection(
            id = "animation_anime",
            title = "Мультфильмы и Аниме HD",
            subtitle = "Полнометражная анимация, онгоинги и аниме в HD (.mkv)",
            badge = "АНИМАЦИЯ HD",
            contentType = ContentType.ANIMATION,
            forumIds = listOf("2343", "1106", "1105", "930", "2365")
        ),
        CinemaCollection(
            id = "documentaries",
            title = "Документальное кино HD",
            subtitle = "Наука, природа, космос и история в HD (BBC, NatGeo, Discovery)",
            badge = "ДОК. HD",
            contentType = ContentType.DOCS,
            forumIds = listOf("314", "1278", "2112")
        )
    )

    /**
     * Parses https://rutracker.org/forum/index.php to discover live categories and subforums.
     */
    fun parseIndexPage(html: String, baseUrl: String = "https://rutracker.org/forum/"): List<ForumCategory> {
        val doc = Jsoup.parse(html, baseUrl)
        val categories = mutableListOf<ForumCategory>()

        val categoryBlocks = doc.select("div.category, #forums_wrap div[id^=c-]")
        if (categoryBlocks.isNotEmpty()) {
            for (catEl in categoryBlocks) {
                val catTitle = catEl.selectFirst("h3.cat_title, .cat_title")?.text()?.cleanSpaces().orEmpty()
                if (catTitle.isBlank()) continue
                val catId = catEl.id().ifBlank { catTitle.hashCode().toString() }
                val sections = extractForumLinks(catEl, catTitle)
                if (sections.isNotEmpty()) {
                    categories.add(ForumCategory(id = catId, title = catTitle, sections = sections))
                }
            }
        }

        // Fallback if layout omits div.category wrappers
        if (categories.isEmpty()) {
            val allSections = extractForumLinks(doc, "Разделы форума")
            if (allSections.isNotEmpty()) {
                categories.add(
                    ForumCategory(
                        id = "all",
                        title = "Разделы RuTracker",
                        sections = allSections
                    )
                )
            }
        }

        return categories
    }

    private fun extractForumLinks(root: Element, categoryTitle: String): List<ForumSection> {
        val seen = LinkedHashMap<String, ForumSection>()
        val anchors = root.select("h4.forumlink a[href*='viewforum.php'], span.sf_title a[href*='viewforum.php'], a.forumlink[href*='viewforum.php'], .f-name a[href*='viewforum.php']")
            .ifEmpty { root.select("a[href*='viewforum.php?f=']") }

        for (a in anchors) {
            val href = a.attr("href")
            val fid = forumIdRegex.find(href)?.groupValues?.getOrNull(1) ?: continue
            val title = a.text().cleanSpaces()
            if (title.length < 2) continue
            val isSub = a.parent()?.hasClass("sf_title") == true
            seen.putIfAbsent(
                fid,
                ForumSection(
                    forumId = fid,
                    title = title,
                    categoryTitle = categoryTitle,
                    isSubforum = isSub
                )
            )
        }
        return seen.values.toList()
    }

    /**
     * Dynamically enriches default collections with live forum IDs discovered on index.php.
     */
    fun buildCollectionsFromIndex(
        categories: List<ForumCategory>,
        referenceYear: Int = CollectionCurator.resolveReferenceYear()
    ): List<CinemaCollection> {
        val defaults = defaultCollections(referenceYear)
        if (categories.isEmpty()) return defaults

        val relevantCategories = categories.filter { cat ->
            val t = cat.title.lowercase()
            t.contains("кино") || t.contains("видео") || t.contains("сериал") ||
                t.contains("мульт") || t.contains("аниме") || t.contains("документал")
        }
        val allSections = (relevantCategories.ifEmpty { categories }).flatMap { it.sections }
        if (allSections.isEmpty()) return defaults

        fun matchIds(predicate: (ForumSection) -> Boolean): List<String> =
            allSections.filter(predicate).map { it.forumId }

        fun isHdOnlyTitle(title: String): Boolean {
            val l = title.lowercase()
            return (l.contains("hd video") || l.contains("(hd)")) &&
                !l.contains("uhd") && !l.contains("4k") && !l.contains("dvd")
        }

        fun isHdOrUhdTitle(title: String): Boolean {
            val l = title.lowercase()
            return (l.contains("hd video") || l.contains("uhd video") || l.contains("4k") || l.contains("2160") || l.contains("(hd)")) &&
                !l.contains("dvd")
        }

        val liveNewMovies = matchIds {
            val t = it.title.lowercase()
            (t.contains("зарубежное кино") || t.contains("новинки")) &&
                isHdOnlyTitle(t) &&
                !t.contains("сериал")
        }
        val liveUhd = matchIds {
            val t = it.title.lowercase()
            (t.contains("uhd") || t.contains("4k") || t.contains("2160")) &&
                !t.contains("сериал") &&
                !t.contains("uhdtv")
        }
        val liveForeignMovies = matchIds {
            val t = it.title.lowercase()
            val c = it.categoryTitle.lowercase()
            (t.contains("арт-хаус") || t.contains("зарубежное кино")) &&
                isHdOnlyTitle(t) &&
                !c.contains("сериал")
        }
        val liveRussianMovies = matchIds {
            val t = it.title.lowercase()
            (t.contains("наше кино") || t.contains("отечественн") || t.contains("российск")) &&
                isHdOrUhdTitle(t) &&
                !t.contains("сериал")
        }
        val liveForeignSeries = matchIds {
            val t = it.title.lowercase()
            val c = it.categoryTitle.lowercase()
            (t.contains("зарубежные сериалы") || (c.contains("сериал") && t.contains("новинки"))) &&
                isHdOrUhdTitle(t) &&
                !t.contains("русские")
        }
        val liveRussianSeries = matchIds {
            val t = it.title.lowercase()
            (t.contains("русские сериалы") || (t.contains("отечественн") && t.contains("сериал"))) &&
                isHdOrUhdTitle(t)
        }
        val liveAnimation = matchIds {
            val t = it.title.lowercase()
            val c = it.categoryTitle.lowercase()
            (t.contains("мульт") || t.contains("аниме") || t.contains("онгоинг") || c.contains("мульт") || c.contains("аниме")) &&
                isHdOrUhdTitle(t)
        }
        val liveDocs = matchIds {
            val t = it.title.lowercase()
            val c = it.categoryTitle.lowercase()
            (t.contains("документал") || c.contains("документал")) && isHdOrUhdTitle(t)
        }

        return defaults.map { col ->
            val discovered = when (col.id) {
                CollectionCurator.HOT_NEW_MOVIES_ID -> liveNewMovies
                "uhd_4k_cinema" -> liveUhd
                "foreign_hd_movies" -> liveForeignMovies
                "russian_movies" -> liveRussianMovies
                "foreign_series" -> liveForeignSeries
                "russian_series" -> liveRussianSeries
                "animation_anime" -> liveAnimation
                "documentaries" -> liveDocs
                else -> emptyList()
            }
            // Prepend live discovered IDs from index.php, preserving leaf fallback IDs
            col.copy(forumIds = (discovered + col.forumIds).distinct())
        }
    }

    /**
     * Parses viewforum.php?f=XX (both subforums table and torrent topic rows).
     */
    fun parseForumPage(
        html: String,
        baseUrl: String = "https://rutracker.org/forum/",
        forumId: String? = null
    ): ForumPageResult {
        val doc = Jsoup.parse(html, baseUrl)
        val forumTitle = doc.selectFirst("h1.maintitle a, h1.maintitle")?.text()?.cleanSpaces()

        // Child subforums (in case this forum is a container category board, e.g. f=313 Зарубежное кино HD)
        val childForums = mutableListOf<ForumSection>()
        val childAnchors = doc.select(
            "table.forumline a.forumlink[href*='viewforum.php'], " +
                "table.forumline h4.forumlink a[href*='viewforum.php'], " +
                "table.forumline span.sf_title a[href*='viewforum.php'], " +
                "table.forums a[href*='viewforum.php?f='], " +
                "#forums_wrap a[href*='viewforum.php?f=']"
        )
        val seenChildIds = HashSet<String>()
        for (a in childAnchors) {
            val fid = forumIdRegex.find(a.attr("href"))?.groupValues?.getOrNull(1) ?: continue
            if (fid == forumId || !seenChildIds.add(fid)) continue
            val title = a.text().cleanSpaces()
            if (title.isNotBlank() && !title.equals("Список форумов", ignoreCase = true)) {
                childForums.add(ForumSection(forumId = fid, title = title, categoryTitle = forumTitle.orEmpty()))
            }
        }

        // Parse torrent rows
        val topics = mutableListOf<ReleaseItem>()
        val seenTopics = HashSet<String>()
        val rows = doc.select("tr.hl-tr, tr[id^=tr-], table.vf-table tr")

        for (row in rows) {
            val topicAnchor = row.selectFirst(
                "a.torTopic, a.tt-text, a.topictitle, a[id^=tt-], a[href*='viewtopic.php?t=']"
            ) ?: continue

            val href = topicAnchor.attr("href")
            val topicId = topicIdRegex.find(href)?.groupValues?.getOrNull(1)
                ?: row.attr("data-topic_id").takeIf { it.isNotBlank() }
                ?: continue

            val rawTitle = topicAnchor.text().cleanSpaces()
            if (rawTitle.length < 4) continue
            // Skip sticky forum rules / announcements that have no torrent stats or size
            val sizeText = extractSizeText(row)
            val seeders = extractIntStat(row, "span.seedmed, b.seedmed, .vf-col-tor span[title*='Сид'], td[title*='Сид']")
            val leechers = extractIntStat(row, "span.leechmed, b.leechmed, .vf-col-tor span[title*='Лич']")

            val isTorrentRow = sizeText.isNotBlank() ||
                seeders > 0 ||
                row.selectFirst("a.tr-dl, .tor-icon, span.seedmed, b.seedmed") != null

            if (!isTorrentRow || isAnnouncementOrRulesTitle(rawTitle)) continue
            if (!seenTopics.add(topicId)) continue

            topics.add(
                createReleaseItem(
                    topicId = topicId,
                    rawTitle = rawTitle,
                    sizeText = sizeText,
                    seeders = seeders,
                    leechers = leechers,
                    forumId = forumId,
                    forumTitle = forumTitle
                )
            )
        }

        return ForumPageResult(topics = topics, childForums = childForums)
    }

    /**
     * Parses tracker.php?nm=... search results table.
     */
    fun parseSearchPage(html: String, baseUrl: String = "https://rutracker.org/forum/"): List<ReleaseItem> {
        val doc = Jsoup.parse(html, baseUrl)
        val results = mutableListOf<ReleaseItem>()
        val seen = HashSet<String>()

        val rows = doc.select("#tor-tbl tbody tr, tr.tCenter.hl-tr, tr[data-topic_id]")
        for (row in rows) {
            val titleAnchor = row.selectFirst("a.tLink, td.t-title-col a[href*='viewtopic.php'], a[href*='viewtopic.php?t=']")
                ?: continue
            val topicId = row.attr("data-topic_id").takeIf { it.isNotBlank() }
                ?: topicIdRegex.find(titleAnchor.attr("href"))?.groupValues?.getOrNull(1)
                ?: continue

            if (!seen.add(topicId)) continue

            val rawTitle = titleAnchor.text().cleanSpaces()
            if (rawTitle.isBlank() || isAnnouncementOrRulesTitle(rawTitle)) continue

            val forumAnchor = row.selectFirst("td.f-name-col a, a.gen[href*='tracker.php?f='], a[href*='viewforum.php?f=']")
            val forumTitle = forumAnchor?.text()?.cleanSpaces()
            val forumId = forumAnchor?.attr("href")?.let { forumIdRegex.find(it)?.groupValues?.getOrNull(1) }

            val sizeText = extractSizeText(row)
            val seeders = extractIntStat(row, "b.seedmed, td.seedmed, span.seedmed")
            val leechers = extractIntStat(row, "td.leechmed, span.leechmed, b.leechmed")

            results.add(
                createReleaseItem(
                    topicId = topicId,
                    rawTitle = rawTitle,
                    sizeText = sizeText,
                    seeders = seeders,
                    leechers = leechers,
                    forumId = forumId,
                    forumTitle = forumTitle
                )
            )
        }
        return results
    }

    /**
     * Parses viewtopic.php?t=XXXXXX for high-res poster, screenshots, magnet link, .torrent link, and plot description.
     */
    fun parseTopicDetails(
        html: String,
        baseUrl: String = "https://rutracker.org/forum/",
        fallbackItem: ReleaseItem? = null
    ): TopicDetails {
        val doc = Jsoup.parse(html, baseUrl)

        val topicId = fallbackItem?.topicId
            ?: doc.selectFirst("a#topic-title, link[rel=canonical]")
                ?.attr("href")
                ?.let { topicIdRegex.find(it)?.groupValues?.getOrNull(1) }
            ?: "0"

        val rawTitle = doc.selectFirst("a#topic-title, h1.maintitle #topic-title, h1.maintitle")
            ?.text()
            ?.cleanSpaces()
            ?.takeIf { it.isNotBlank() }
            ?: fallbackItem?.rawTitle
            ?: "Раздача #$topicId"

        val magnetUri = doc.selectFirst("a.magnet-link[href^='magnet:'], a[href^='magnet:?xt=urn:btih:']")
            ?.attr("href")
            ?.trim()
            ?: fallbackItem?.magnetUri

        val infoHash = magnetUri?.let { btihRegex.find(it)?.groupValues?.getOrNull(1)?.lowercase() }
            ?: doc.selectFirst("#tor-hash, span[title*='hash']")?.text()?.trim()?.takeIf { it.length == 40 }

        val dlHref = doc.selectFirst("a.dl-link[href*='dl.php'], a[href*='dl.php?t=']")?.absUrl("href")
            ?.takeIf { it.isNotBlank() }

        val seeders = extractIntStat(doc, "span.seed b, span.seedmed, b.seedmed")
            .takeIf { it > 0 } ?: (fallbackItem?.seeders ?: 0)
        val leechers = extractIntStat(doc, "span.leech b, span.leechmed")
            .takeIf { it > 0 } ?: (fallbackItem?.leechers ?: 0)
        val sizeText = doc.selectFirst("span#tor-size-humn, td.tor-size, a.dl-link")
            ?.text()
            ?.cleanSpaces()
            ?.let { extractHumanSizeFromText(it) }
            ?.takeIf { it.isNotBlank() }
            ?: fallbackItem?.sizeText.orEmpty()

        val firstPost = doc.selectFirst("div.post_body, td.post_body")
        val images = extractPostImages(firstPost)
        val posterUrl = images.firstOrNull() ?: fallbackItem?.posterUrl
        val screenshots = images.drop(1).take(8)

        val postText = firstPost?.wholeText().orEmpty()
        val ratingKp = kpRatingRegex.find(postText)?.groupValues?.getOrNull(1) ?: fallbackItem?.ratingKp
        val ratingImdb = imdbRatingRegex.find(postText)?.groupValues?.getOrNull(1) ?: fallbackItem?.ratingImdb

        val description = extractDescription(firstPost)
        val specs = extractSpecs(firstPost)

        val baseRelease = createReleaseItem(
            topicId = topicId,
            rawTitle = rawTitle,
            sizeText = sizeText,
            seeders = seeders,
            leechers = leechers,
            forumId = fallbackItem?.forumId,
            forumTitle = fallbackItem?.forumTitle
        ).copy(
            posterUrl = posterUrl,
            magnetUri = magnetUri,
            ratingKp = ratingKp,
            ratingImdb = ratingImdb
        )

        return TopicDetails(
            release = baseRelease,
            posterUrl = posterUrl,
            screenshots = screenshots,
            description = description,
            specs = specs,
            magnetUri = magnetUri,
            torrentDownloadUrl = dlHref,
            infoHash = infoHash
        )
    }

    /**
     * Checks if HTML indicates a logged-in RuTracker session or a CAPTCHA challenge on login.php.
     */
    fun detectLoggedInUser(html: String): String? {
        val doc = Jsoup.parse(html)
        return doc.selectFirst("#logged-in-username")?.text()?.cleanSpaces()?.takeIf { it.isNotBlank() }
    }

    data class HeaderSessionInfo(
        val username: String,
        val userId: String,
        val profileUrl: String?,
        val pmStatus: String
    )

    fun parseHeaderSessionInfo(html: String, baseUrl: String = "https://rutracker.org/forum/"): HeaderSessionInfo? {
        val doc = Jsoup.parse(html, baseUrl)
        val userAnchor = doc.selectFirst("a#logged-in-username, #logged-in-username") ?: return null
        val username = userAnchor.text().cleanSpaces().takeIf { it.isNotBlank() } ?: return null
        val href = userAnchor.absUrl("href").ifBlank { userAnchor.attr("href") }
        val userId = Regex("""[?&]u=(\d+)""").find(href)?.groupValues?.getOrNull(1).orEmpty()
        val pmText = doc.selectFirst("#pm-link, a[href*='privmsg.php']")?.text()?.cleanSpaces()
            ?.takeIf { it.isNotBlank() }
            ?: "ЛС активны"
        return HeaderSessionInfo(
            username = username,
            userId = userId,
            profileUrl = href.takeIf { it.isNotBlank() },
            pmStatus = pmText
        )
    }

    /**
     * Parses RuTracker's profile.php?mode=viewprofile&u=XXXX page for avatar, tenure, registration date, role, messages, and traffic stats.
     */
    fun parseUserProfilePage(
        html: String,
        baseUrl: String = "https://rutracker.org/forum/",
        fallbackUsername: String = "",
        fallbackUserId: String = "",
        pmStatus: String = "Нет новых ЛС"
    ): RuTrackerUserProfile {
        val doc = Jsoup.parse(html, baseUrl)

        val username = doc.selectFirst("h1.pagetitle span, h1.maintitle .editable, #logged-in-username")
            ?.text()
            ?.cleanSpaces()
            ?.takeIf { it.isNotBlank() && !it.contains("Профиль пользователя", ignoreCase = true) }
            ?: fallbackUsername.ifBlank { "Пользователь RuTracker" }

        val avatarEl = doc.selectFirst("#avatar-img img[src], p.avatar img[src], .avatar img[src], img[src*='/avatars/']")
        val avatarUrl = avatarEl?.let { el ->
            val abs = el.absUrl("src")
            when {
                abs.startsWith("http") -> abs
                el.attr("src").startsWith("//") -> "https:${el.attr("src")}"
                else -> null
            }
        }

        var role = "Пользователь"
        var tenure = ""
        var registered = ""
        var messages = ""
        var location = ""
        var uploaded = ""
        var downloadedOrRare = ""

        val rows = doc.select("table.user_details tr, .user_details tr, table.forumline tr")
        for (row in rows) {
            val keyText = row.selectFirst("th")?.text()?.cleanSpaces()?.trimEnd(':')
                ?: row.children().firstOrNull()?.text()?.cleanSpaces()?.trimEnd(':')
                ?: continue
            val valEl = row.selectFirst("td") ?: row.children().getOrNull(1) ?: continue
            val valText = valEl.text().cleanSpaces()
            if (valText.isBlank()) continue

            when {
                keyText.equals("Роль", ignoreCase = true) || keyText.equals("Звание", ignoreCase = true) ->
                    role = valText
                keyText.contains("Стаж", ignoreCase = true) ->
                    tenure = valText
                keyText.contains("Зарегистрирован", ignoreCase = true) ->
                    registered = valText
                keyText.contains("Всего сообщений", ignoreCase = true) || keyText.equals("Сообщения", ignoreCase = true) ->
                    messages = valText.substringBefore('[').substringBefore('(').trim()
                keyText.contains("Откуда", ignoreCase = true) -> {
                    val flagAlt = valEl.selectFirst("img[alt], img[title]")?.let {
                        it.attr("title").ifBlank { it.attr("alt") }
                    }?.cleanSpaces()
                    location = listOfNotNull(valText.takeIf { it.isNotBlank() }, flagAlt)
                        .distinct()
                        .joinToString(" ")
                        .trim()
                }
                keyText.contains("Отдано", ignoreCase = true) -> {
                    if (valText.any { it.isDigit() }) uploaded = valText
                }
                keyText.contains("Скачано", ignoreCase = true) || keyText.contains("редких", ignoreCase = true) -> {
                    if (valText.any { it.isDigit() }) downloadedOrRare = valText
                }
            }
        }

        // Also check dedicated AJAX/inline upload/download spans if present in profile template
        if (uploaded.isBlank()) {
            uploaded = doc.selectFirst("#u_up_total, .tor-stat-ul")?.text()?.cleanSpaces()
                ?.takeIf { it.any(Char::isDigit) }.orEmpty()
        }
        if (downloadedOrRare.isBlank()) {
            downloadedOrRare = doc.selectFirst("#u_down_total, #u_up_bonus, .tor-stat-dl")?.text()?.cleanSpaces()
                ?.takeIf { it.any(Char::isDigit) }.orEmpty()
        }

        return RuTrackerUserProfile(
            username = username,
            userId = fallbackUserId,
            avatarUrl = avatarUrl,
            role = role,
            tenure = tenure,
            registeredDate = registered,
            messagesCount = messages.ifBlank { "—" },
            uploaded = uploaded,
            downloadedOrRare = downloadedOrRare,
            location = location,
            pmStatus = pmStatus,
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    fun hasLoginCaptcha(html: String): Boolean {
        return html.contains("cap_sid", ignoreCase = true) ||
            html.contains("cap_code_", ignoreCase = true)
    }

    private fun extractPostImages(postBody: Element?): List<String> {
        if (postBody == null) return emptyList()
        val ordered = LinkedHashSet<String>()

        // 1. RuTracker standard right/left aligned cover posters (<var class="postImg postImgAligned" title="https://...">)
        for (el in postBody.select("var.postImg.postImgAligned[title], var.postImgAligned[title]")) {
            normalizeImageUrl(el.attr("title"))?.let { if (isValidContentImage(it)) ordered.add(it) }
        }

        // 2. Other non-spoiler top-level var.postImg elements before spoilers (covers placed centered)
        for (el in postBody.select("var.postImg[title]")) {
            val insideSpoiler = el.parents().any { it.hasClass("sp-wrap") || it.hasClass("sp-body") }
            if (!insideSpoiler) {
                normalizeImageUrl(el.attr("title"))?.let { if (isValidContentImage(it)) ordered.add(it) }
            }
        }

        // 3. Direct <img> tags + spoiler screenshots
        for (el in postBody.select("var.postImg[title], img[src]")) {
            val raw = if (el.tagName() == "var") el.attr("title") else el.absUrl("src").ifBlank { el.attr("src") }
            normalizeImageUrl(raw)?.let { if (isValidContentImage(it)) ordered.add(it) }
        }

        return ordered.toList()
    }

    private fun normalizeImageUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            else -> null
        }
    }

    private fun isValidContentImage(url: String): Boolean {
        val lower = url.lowercase()
        val blockedFragments = listOf(
            "static.rutracker",
            "/smiles/",
            "kinopoisk.ru/rating",
            "rating.kinopoisk",
            "tracker.",
            "/banners/",
            "radikal.ru/fp",
            "imdb.com",
            "spacer.gif",
            "icon_",
            "button"
        )
        if (blockedFragments.any { lower.contains(it) }) return false
        if (lower.endsWith(".gif") && !lower.contains("poster")) return false
        return true
    }

    private fun extractDescription(postBody: Element?): String {
        if (postBody == null) return ""
        // Clone without spoilers so technical MediaInfo sheets don't flood the movie plot
        val clone = postBody.clone()
        clone.select("div.sp-wrap, table, .post-b:contains(MediaInfo)").remove()

        val lines = clone.wholeText()
            .lines()
            .map { it.cleanSpaces() }
            .filter { it.isNotBlank() }

        val descMarkerIndex = lines.indexOfFirst { line ->
            line.startsWith("Описание", ignoreCase = true) ||
                line.startsWith("О фильме", ignoreCase = true) ||
                line.startsWith("Сюжет", ignoreCase = true) ||
                line.startsWith("О сериале", ignoreCase = true)
        }

        if (descMarkerIndex >= 0) {
            val inlineText = lines[descMarkerIndex]
                .substringAfter(':', "")
                .trim()
            val collected = mutableListOf<String>()
            if (inlineText.length > 15) collected.add(inlineText)

            for (i in (descMarkerIndex + 1) until minOf(lines.size, descMarkerIndex + 8)) {
                val next = lines[i]
                if (isSpecHeaderLine(next)) break
                collected.add(next)
            }
            val joined = collected.joinToString(" ").trim()
            if (joined.isNotBlank()) return joined.take(900)
        }

        // Fallback: pick longest narrative paragraph
        return lines
            .filter { it.length > 70 && !isSpecHeaderLine(it) }
            .maxByOrNull { it.length }
            ?.take(700)
            .orEmpty()
    }

    private fun extractSpecs(postBody: Element?): List<Pair<String, String>> {
        if (postBody == null) return emptyList()
        val targetKeys = listOf(
            "Продолжительность",
            "Перевод",
            "Субтитры",
            "Оригинальная аудиодорожка",
            "Качество видео",
            "Качество",
            "Видео",
            "Аудио",
            "Аудио 1",
            "В ролях"
        )
        val clone = postBody.clone()
        clone.select("div.sp-wrap").remove()
        val specs = mutableListOf<Pair<String, String>>()
        val seenKeys = HashSet<String>()

        for (rawLine in clone.wholeText().lines()) {
            val line = rawLine.cleanSpaces()
            val colonIdx = line.indexOf(':')
            if (colonIdx !in 3..32) continue
            val key = line.substring(0, colonIdx).trim()
            val value = line.substring(colonIdx + 1).trim()
            if (value.isBlank() || value.length > 180) continue
            val matchedKey = targetKeys.firstOrNull { key.equals(it, ignoreCase = true) } ?: continue
            if (seenKeys.add(matchedKey.lowercase())) {
                specs.add(matchedKey to value)
            }
            if (specs.size >= 7) break
        }
        return specs
    }

    private fun isSpecHeaderLine(line: String): Boolean {
        val prefixes = listOf(
            "Страна:", "Жанр:", "Год выпуска:", "Продолжительность:", "Перевод:",
            "Субтитры:", "Режиссер:", "Режиссёр:", "В ролях:", "Качество",
            "Формат", "Видео:", "Аудио", "Сэмпл", " Доп. информация"
        )
        return prefixes.any { line.startsWith(it, ignoreCase = true) }
    }

    private fun isAnnouncementOrRulesTitle(title: String): Boolean {
        val lower = title.lowercase()
        return lower.startsWith("правила раздела") ||
            lower.startsWith("объявление:") ||
            lower.startsWith("путеводитель по разделу") ||
            lower.startsWith("faq ") ||
            lower.contains("как оформить раздачу") ||
            lower.contains("список форумов")
    }

    private fun createReleaseItem(
        topicId: String,
        rawTitle: String,
        sizeText: String,
        seeders: Int,
        leechers: Int,
        forumId: String?,
        forumTitle: String?
    ): ReleaseItem {
        val parsed = ReleaseTitleParser.parse(rawTitle)
        return ReleaseItem(
            topicId = topicId,
            rawTitle = rawTitle,
            cleanTitle = parsed.cleanTitle,
            originalTitle = parsed.originalTitle,
            year = parsed.year,
            countries = parsed.countries,
            genres = parsed.genres,
            director = parsed.director,
            qualityBadge = parsed.qualityBadge,
            audioBadge = parsed.audioBadge,
            seasonEpisodeInfo = parsed.seasonEpisodeInfo,
            sizeText = sizeText,
            sizeBytesApprox = parseApproxBytes(sizeText),
            seeders = seeders,
            leechers = leechers,
            forumId = forumId,
            forumTitle = forumTitle,
            isSeries = parsed.isSeries
        )
    }

    private fun extractSizeText(row: Element): String {
        val raw = row.selectFirst("a.tr-dl, td.tor-size u, td.tor-size, .vf-col-tor a.f-dl, a[href*='dl.php']")
            ?.text()
            ?.cleanSpaces()
            .orEmpty()
        return extractHumanSizeFromText(raw)
    }

    private fun extractHumanSizeFromText(text: String): String {
        val match = Regex("""(\d+(?:[.,]\d+)?)\s*(GB|MB|KB|TB|ГБ|МБ|КБ|ТБ)""", RegexOption.IGNORE_CASE)
            .find(text.replace('\u00A0', ' '))
            ?: return ""
        val num = match.groupValues[1].replace(',', '.')
        val unit = when (match.groupValues[2].uppercase()) {
            "GB", "ГБ" -> "ГБ"
            "MB", "МБ" -> "МБ"
            "TB", "ТБ" -> "ТБ"
            else -> "КБ"
        }
        return "$num $unit"
    }

    private fun parseApproxBytes(sizeText: String): Long {
        val parts = sizeText.split(' ')
        val value = parts.getOrNull(0)?.toDoubleOrNull() ?: return 0L
        return when (parts.getOrNull(1)?.uppercase()) {
            "ТБ", "TB" -> (value * 1024.0 * 1024.0 * 1024.0 * 1024.0).toLong()
            "ГБ", "GB" -> (value * 1024.0 * 1024.0 * 1024.0).toLong()
            "МБ", "MB" -> (value * 1024.0 * 1024.0).toLong()
            else -> (value * 1024.0).toLong()
        }
    }

    private fun extractIntStat(root: Element, selector: String): Int {
        val text = root.selectFirst(selector)?.text().orEmpty()
        val digits = text.filter { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    private fun String.cleanSpaces(): String =
        replace('\u00A0', ' ')
            .replace("&#8595;", "")
            .replace("↓", "")
            .replace(Regex("""\s+"""), " ")
            .trim()
}
