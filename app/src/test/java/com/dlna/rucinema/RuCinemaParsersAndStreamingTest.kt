package com.dlna.rucinema

import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.data.parser.ReleaseTitleParser
import com.dlna.rucinema.data.parser.RuTrackerHtmlParser
import com.dlna.rucinema.torrent.EpisodeNameParser
import com.dlna.rucinema.torrent.HttpRangeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuCinemaParsersAndStreamingTest {

    @Test
    fun `parse ReleaseTitle extracts movie and 4K HDR audio badges`() {
        val raw = "Дюна: Часть вторая / Dune: Part Two (Дени Вильнёв / Denis Villeneuve) [2024, США, Канада, фантастика, боевик, драма, WEB-DL 2160p, HDR10, Dolby Vision] Dub + Original"
        val parsed = ReleaseTitleParser.parse(raw)

        assertEquals("Дюна: Часть вторая", parsed.cleanTitle)
        assertEquals("Dune: Part Two", parsed.originalTitle)
        assertEquals("2024", parsed.year)
        assertTrue(parsed.countries.orEmpty().contains("США"))
        assertTrue(parsed.genres.orEmpty().contains("фантастика"))
        assertTrue(parsed.qualityBadge.contains("4K UHD"))
        assertEquals("Дубляж", parsed.audioBadge)
        assertFalse(parsed.isSeries)
    }

    @Test
    fun `parse ReleaseTitle detects TV series and studio voiceover`() {
        val raw = "Сёгун / Shogun / Сезон: 1 / Серии: 1-10 из 10 (Джонатан ван Тюллекен) [2024, США, драма, история, WEB-DL 1080p] MVO (HDRezka Studio)"
        val parsed = ReleaseTitleParser.parse(raw)

        assertEquals("Сёгун", parsed.cleanTitle)
        assertEquals("Shogun", parsed.originalTitle)
        assertTrue(parsed.isSeries)
        assertEquals("1080p", parsed.qualityBadge)
        assertEquals("HDRezka", parsed.audioBadge)
        assertNotNull(parsed.seasonEpisodeInfo)
    }

    @Test
    fun `parseIndexPage discovers forum categories and builds live collections`() {
        val indexHtml = """
            <html><body>
              <div id="forums_wrap">
                <div class="category" id="c-2">
                  <h3 class="cat_title"><a href="index.php?c=2">Кино, Видео и ТВ</a></h3>
                  <h4 class="forumlink"><a href="viewforum.php?f=7">Зарубежное кино</a></h4>
                  <span class="sf_title"><a href="viewforum.php?f=252">Фильмы 2021-2026</a></span>
                  <span class="sf_title"><a href="viewforum.php?f=1457">UHD Video 4K</a></span>
                  <h4 class="forumlink"><a href="viewforum.php?f=22">Наше кино</a></h4>
                </div>
                <div class="category" id="c-18">
                  <h3 class="cat_title"><a href="index.php?c=18">Сериалы</a></h3>
                  <h4 class="forumlink"><a href="viewforum.php?f=189">Зарубежные сериалы</a></h4>
                  <h4 class="forumlink"><a href="viewforum.php?f=9">Русские сериалы</a></h4>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val categories = RuTrackerHtmlParser.parseIndexPage(indexHtml)
        assertEquals(2, categories.size)
        assertEquals(4, categories[0].sections.size)

        val collections = RuTrackerHtmlParser.buildCollectionsFromIndex(categories)
        val uhd = collections.first { it.id == "uhd_4k_cinema" }
        assertTrue(uhd.forumIds.contains("1457"))
    }

    @Test
    fun `parseForumPage skips sticky rules and extracts torrent items with seeders`() {
        val forumHtml = """
            <html><body>
              <h1 class="maintitle"><a href="viewforum.php?f=252">Фильмы 2024-2026</a></h1>
              <table class="vf-table">
                <tr class="hl-tr" id="tr-100">
                  <td><a class="torTopic" href="viewtopic.php?t=100">Правила раздела Кино</a></td>
                  <td></td>
                </tr>
                <tr class="hl-tr" id="tr-6501234">
                  <td><a class="torTopic tt-text" href="viewtopic.php?t=6501234">Интерстеллар / Interstellar (Кристофер Нолан) [2014, США, фантастика, BDRemux 2160p, HDR] Dub</a></td>
                  <td class="vf-col-tor">
                    <span class="seedmed">412</span>
                    <span class="leechmed">19</span>
                    <a class="tr-dl" href="dl.php?t=6501234">58.40&nbsp;GB &#8595;</a>
                  </td>
                </tr>
              </table>
            </body></html>
        """.trimIndent()

        val page = RuTrackerHtmlParser.parseForumPage(forumHtml, forumId = "252")
        assertEquals(1, page.topics.size)
        val movie = page.topics.first()
        assertEquals("6501234", movie.topicId)
        assertEquals("Интерстеллар", movie.cleanTitle)
        assertEquals(412, movie.seeders)
        assertEquals("58.40 ГБ", movie.sizeText)
    }

    @Test
    fun `parseTopicDetails extracts var postImg poster magnet ratings and description`() {
        val topicHtml = """
            <html><body>
              <h1 class="maintitle"><a id="topic-title" href="viewtopic.php?t=6509999">Оппенгеймер / Oppenheimer (Кристофер Нолан) [2023, США, биография, драма, BDRip 1080p] Dub</a></h1>
              <a class="magnet-link" href="magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Oppenheimer">Magnet</a>
              <a class="dl-link" href="dl.php?t=6509999">Скачать .torrent</a>
              <span class="seed"><b>275</b></span>
              <div class="post_body">
                <var class="postImg" title="https://static.rutracker.cc/smiles/icon_smile.gif"></var>
                <var class="postImg postImgAligned img-right" title="https://i122.fastpic.org/big/2024/oppenheimer_poster.jpg"></var>
                <var class="postImg" title="https://i122.fastpic.org/big/2024/shot1.png"></var>
                Страна: США<br/>
                Продолжительность: 03:00:09<br/>
                Перевод: Профессиональный (полное дублирование)<br/>
                Кинопоиск: 8.2 / IMDb: 8.4<br/>
                Описание: История жизни американского физика-теоретика Роберта Оппенгеймера, руководившего Манхэттенским проектом.<br/>
              </div>
            </body></html>
        """.trimIndent()

        val details = RuTrackerHtmlParser.parseTopicDetails(topicHtml)
        assertEquals("https://i122.fastpic.org/big/2024/oppenheimer_poster.jpg", details.posterUrl)
        assertEquals(1, details.screenshots.size)
        assertEquals("0123456789abcdef0123456789abcdef01234567", details.infoHash)
        assertEquals("8.2", details.release.ratingKp)
        assertEquals("8.4", details.release.ratingImdb)
        assertTrue(details.description.contains("Роберта Оппенгеймера"))
        assertTrue(details.specs.any { it.first == "Продолжительность" })
    }

    @Test
    fun `HttpRangeParser handles open ended bounded and suffix byte ranges`() {
        val total = 10_000_000L

        val full = HttpRangeParser.parse(null, total)
        assertFalse(full.isPartial)
        assertEquals(0L, full.start)
        assertEquals(total, full.contentLength)

        val openRange = HttpRangeParser.parse("bytes=1048576-", total)
        assertTrue(openRange.isPartial)
        assertEquals(1048576L, openRange.start)
        assertEquals(total - 1L, openRange.endInclusive)

        val bounded = HttpRangeParser.parse("bytes=100-199", total)
        assertTrue(bounded.isPartial)
        assertEquals(100L, bounded.contentLength)

        val suffix = HttpRangeParser.parse("bytes=-65536", total)
        assertTrue(suffix.isPartial)
        assertEquals(total - 65536L, suffix.start)
        assertEquals(65536L, suffix.contentLength)
    }

    @Test
    fun `EpisodeNameParser filters sample clips and sorts episodes naturally`() {
        val rawFiles = listOf(
            TorrentVideoFile(0, "Shogun.S01E10.1080p.mkv", "Season 1/Shogun.S01E10.1080p.mkv", 2_500_000_000L, "Сезон 1 • Серия 10"),
            TorrentVideoFile(1, "sample.mkv", "Sample/sample.mkv", 15_000_000L, null),
            TorrentVideoFile(2, "Shogun.S01E02.1080p.mkv", "Season 1/Shogun.S01E02.1080p.mkv", 2_400_000_000L, "Сезон 1 • Серия 02"),
            TorrentVideoFile(3, "cover.jpg", "cover.jpg", 450_000L, null),
            TorrentVideoFile(4, "Shogun.S01E01.1080p.mkv", "Season 1/Shogun.S01E01.1080p.mkv", 2_600_000_000L, "Сезон 1 • Серия 01")
        )

        val sorted = EpisodeNameParser.filterAndSortVideoFiles(rawFiles)
        assertEquals(3, sorted.size)
        assertEquals(4, sorted[0].index) // E01
        assertEquals(2, sorted[1].index) // E02
        assertEquals(0, sorted[2].index) // E10
    }

    @Test
    fun `parseHeaderSessionInfo and parseUserProfilePage extract RuTracker account statistics`() {
        val headerHtml = """
            <html><body>
              <a id="logged-in-username" href="profile.php?mode=viewprofile&amp;u=4512345">kolyan201412</a>
              <a id="pm-link" href="privmsg.php?folder=inbox">ЛС: нет новых</a>
            </body></html>
        """.trimIndent()

        val header = RuTrackerHtmlParser.parseHeaderSessionInfo(headerHtml)
        assertNotNull(header)
        assertEquals("kolyan201412", header!!.username)
        assertEquals("4512345", header.userId)

        val profileHtml = """
            <html><body>
              <h1 class="pagetitle">Профиль пользователя: <span>kolyan201412</span></h1>
              <div id="avatar-img"><img src="https://static.rutracker.cc/avatars/1/23/4512345.png" /></div>
              <table class="user_details">
                <tr><th>Роль:</th><td>Пользователь</td></tr>
                <tr><th>Стаж:</th><td>11 лет 3 месяца</td></tr>
                <tr><th>Зарегистрирован:</th><td>12-Сен-2015</td></tr>
                <tr><th>Всего сообщений:</th><td>48 [Найти все сообщения]</td></tr>
                <tr><th>Отдано:</th><td>2.45 TB</td></tr>
              </table>
            </body></html>
        """.trimIndent()

        val profile = RuTrackerHtmlParser.parseUserProfilePage(
            html = profileHtml,
            fallbackUsername = header.username,
            fallbackUserId = header.userId,
            pmStatus = header.pmStatus
        )
        assertEquals("kolyan201412", profile.username)
        assertEquals("4512345", profile.userId)
        assertEquals("https://static.rutracker.cc/avatars/1/23/4512345.png", profile.avatarUrl)
        assertEquals("11 лет 3 месяца", profile.tenure)
        assertEquals("12-Сен-2015", profile.registeredDate)
        assertEquals("48", profile.messagesCount)
        assertEquals("2.45 TB", profile.uploaded)
    }
}

