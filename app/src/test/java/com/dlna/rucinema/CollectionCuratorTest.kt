package com.dlna.rucinema

import com.dlna.rucinema.data.CollectionCurator
import com.dlna.rucinema.data.model.ForumSection
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.parser.RuTrackerHtmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionCuratorTest {

    private fun release(
        id: String,
        title: String,
        year: String?,
        seeders: Int = 50,
        rawTitle: String = "$title [$year, WEB-DL 1080p]"
    ) = ReleaseItem(
        topicId = id,
        rawTitle = rawTitle,
        cleanTitle = title,
        year = year,
        seeders = seeders
    )

    @Test
    fun referenceYearHasNo2030CapAndGuardsResetClock() {
        assertEquals(2025, CollectionCurator.resolveReferenceYear(1970))
        assertEquals(2025, CollectionCurator.resolveReferenceYear(2020))
        assertEquals(2026, CollectionCurator.resolveReferenceYear(2026))
        assertEquals(2027, CollectionCurator.resolveReferenceYear(2027))
        assertEquals(2031, CollectionCurator.resolveReferenceYear(2031))
        assertEquals(2035, CollectionCurator.resolveReferenceYear(2035))
    }

    @Test
    fun hotNewMoviesSubtitleMatchesActualFilterRangeAcrossYearRollover() {
        for (year in listOf(2026, 2027, 2031)) {
            val range = CollectionCurator.hotNewMoviesRange(year)
            assertEquals((year - 2)..year, range)

            val expectedSubtitle = "Свежие фильмы ${year - 2}–$year в 1080p и 4K (.mkv) по числу сидов"
            assertEquals(expectedSubtitle, CollectionCurator.hotNewMoviesSubtitle(year))

            val fromDefaults = RuTrackerHtmlParser.defaultCollections(year)
                .first { it.id == CollectionCurator.HOT_NEW_MOVIES_ID }
            assertEquals(expectedSubtitle, fromDefaults.subtitle)

            val fromIndex = RuTrackerHtmlParser.buildCollectionsFromIndex(emptyList(), year)
                .first { it.id == CollectionCurator.HOT_NEW_MOVIES_ID }
            assertEquals(expectedSubtitle, fromIndex.subtitle)
        }
    }

    @Test
    fun yearRolloverShiftsFreshnessWindowPast2030AndTriggersFallbackQueryWhenLight() {
        val pool = listOf(
            release("1", "Фильм A", "2031", seeders = 120),
            release("2", "Фильм B", "2031", seeders = 90),
            release("3", "Фильм C", "2030", seeders = 150),
            release("4", "Фильм D", "2030", seeders = 80),
            release("5", "Фильм E", "2029", seeders = 200),
            release("6", "Фильм F", "2029", seeders = 70),
            release("7", "Фильм Старый 2028", "2028", seeders = 500),
            release("8", "Фильм Старый 2026", "2026", seeders = 900)
        )

        val curated2031 = CollectionCurator.curateCollectionItems(
            items = pool,
            collectionId = CollectionCurator.HOT_NEW_MOVIES_ID,
            referenceYear = 2031
        )
        assertEquals(listOf("3", "1", "2", "4", "5", "6"), curated2031.map { it.topicId })
        assertTrue(curated2031.all { (it.year?.toIntOrNull() ?: 0) >= 2029 })

        assertEquals(listOf(2031, 2030), CollectionCurator.primaryHotQueryYears(2031))
        assertEquals(2029, CollectionCurator.fallbackHotQueryYear(2031))
        assertTrue(CollectionCurator.needsFallbackHotYear(pool.take(4), 2031))

        val richPrimary = (1..16).map { idx -> release("p$idx", "Премьера $idx", "2031", seeders = 100 + idx) }
        assertFalse(CollectionCurator.needsFallbackHotYear(richPrimary, 2031))
    }

    @Test
    fun emptyAndSparseResultsFallbackCleanlyWithoutEmptyShelf() {
        assertTrue(
            CollectionCurator.curateCollectionItems(
                items = emptyList(),
                collectionId = CollectionCurator.HOT_NEW_MOVIES_ID,
                referenceYear = 2027
            ).isEmpty()
        )
        assertTrue(
            CollectionCurator.curateCollectionItems(
                items = emptyList(),
                collectionId = "uhd_4k_cinema",
                referenceYear = 2027
            ).isEmpty()
        )

        // Fewer than 6 strict recent items (2025..2027) -> widens to 4-year window (2023..2027)
        val sparse = listOf(
            release("1", "Новый 1", "2027", seeders = 80),
            release("2", "Новый 2", "2026", seeders = 70),
            release("3", "Средний 2024", "2024", seeders = 95),
            release("4", "Средний 2023", "2023", seeders = 60),
            release("5", "Классика 1999", "1999", seeders = 900)
        )
        val widened = CollectionCurator.curateCollectionItems(sparse, CollectionCurator.HOT_NEW_MOVIES_ID, 2027)
        assertEquals(listOf("1", "2", "3", "4"), widened.map { it.topicId })

        // No items within 4 years at all (or missing years) -> preserves unique topics rather than emptying shelf
        val classicsOnly = listOf(
            release("10", "Без года", null, seeders = 120),
            release("11", "Классика", "1985", seeders = 300)
        )
        val preserved = CollectionCurator.curateCollectionItems(classicsOnly, CollectionCurator.HOT_NEW_MOVIES_ID, 2027)
        assertEquals(listOf("11", "10"), preserved.map { it.topicId })
    }

    @Test
    fun deduplicatesRepeatedTitlesWhenEnoughUniqueTitlesExistAndKeepsRipsWhenSmall() {
        // 8 unique titles + duplicate rips (including ё/е, punctuation, and SD/XviD rip with more seeders)
        val abundant = listOf(
            release("t1_sd", "Ёлки 11", "2026", seeders = 999, rawTitle = "Ёлки 11 [2026, DVDRip XviD]"),
            release("t1_hd", "Елки 11", "2026", seeders = 150, rawTitle = "Елки 11 [2026, WEB-DL 1080p]"),
            release("t2_a", "Дюна: Часть вторая", "2026", seeders = 300),
            release("t2_b", "Дюна Часть вторая", "2026", seeders = 120),
            release("t3", "Фильм 3", "2026", seeders = 110),
            release("t4", "Фильм 4", "2026", seeders = 105),
            release("t5", "Фильм 5", "2026", seeders = 100),
            release("t6", "Фильм 6", "2026", seeders = 95),
            release("t7", "Фильм 7", "2026", seeders = 90),
            release("t8", "Фильм 8", "2026", seeders = 85)
        )
        val deduped = CollectionCurator.curateCollectionItems(abundant, CollectionCurator.HOT_NEW_MOVIES_ID, 2026)
        assertEquals(8, deduped.size)
        assertTrue(deduped.any { it.topicId == "t1_hd" })
        assertFalse(deduped.any { it.topicId == "t1_sd" })
        assertTrue(deduped.any { it.topicId == "t2_a" })
        assertFalse(deduped.any { it.topicId == "t2_b" })

        // Fewer than 8 unique titles -> keeps alternative rips so shelf is not starved, while deduplicating topicId
        val smallPool = listOf(
            release("s1", "Дюна", "2026", seeders = 300),
            release("s1", "Дюна", "2026", seeders = 300),
            release("s2", "Дюна", "2026", seeders = 200),
            release("s3", "Оппенгеймер", "2026", seeders = 180),
            release("s4", "Оппенгеймер", "2026", seeders = 140),
            release("s5", "!!!", "2026", seeders = 100),
            release("s6", "...", "2026", seeders = 90)
        )
        val kept = CollectionCurator.curateCollectionItems(smallPool, "uhd_4k_cinema", 2026)
        assertEquals(6, kept.size)
        assertEquals(listOf("s1", "s2", "s3", "s4", "s5", "s6"), kept.map { it.topicId })
    }

    @Test
    fun prioritizeChildForumsAdaptsDynamicallyToFutureYears() {
        val children = listOf(
            ForumSection("1", "Фильмы до 1990", "Кино"),
            ForumSection("2", "Фильмы 2016-2020", "Кино"),
            ForumSection("3", "Фильмы 2021-2026", "Кино"),
            ForumSection("4", "Фильмы 2027-2031", "Кино"),
            ForumSection("5", "Зарубежное кино (HD Video)", "Кино")
        )

        val ordered2031 = CollectionCurator.prioritizeChildForums(children, referenceYear = 2031)
        assertEquals(listOf("4", "3", "5", "2", "1"), ordered2031.map { it.forumId })
    }
}
