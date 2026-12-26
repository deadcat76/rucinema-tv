package com.dlna.rucinema.data

import com.dlna.rucinema.data.model.ForumSection
import com.dlna.rucinema.data.model.ReleaseItem
import java.util.Calendar

internal object CollectionCurator {
    const val HOT_NEW_MOVIES_ID = "hot_new_movies"
    const val MIN_REFERENCE_YEAR = 2025
    const val HOT_STRICT_WINDOW_YEARS = 2
    const val HOT_FALLBACK_WINDOW_YEARS = 4
    const val HOT_PRIMARY_DISTINCT_TARGET = 16
    const val HOT_STRICT_MIN_ITEMS = 6
    const val DEDUPE_MIN_DISTINCT_TITLES = 8
    const val MAX_SHELF_ITEMS = 36

    private val yearRegex = Regex("""\b(19\d{2}|20\d{2}|21\d{2})\b""")

    /**
     * Resolves the reference year without an upper cap (avoiding an artificial 2030 ceiling),
     * while guarding against TV boxes with reset RTC clocks (e.g. 1970 or 2015).
     */
    fun resolveReferenceYear(
        calendarYear: Int = Calendar.getInstance().get(Calendar.YEAR)
    ): Int = calendarYear.coerceAtLeast(MIN_REFERENCE_YEAR)

    fun hotNewMoviesRange(referenceYear: Int = resolveReferenceYear()): IntRange {
        val year = resolveReferenceYear(referenceYear)
        return (year - HOT_STRICT_WINDOW_YEARS)..year
    }

    fun hotNewMoviesSubtitle(referenceYear: Int = resolveReferenceYear()): String {
        val range = hotNewMoviesRange(referenceYear)
        return "Свежие фильмы ${range.first}–${range.last} в 1080p и 4K (.mkv) по числу сидов"
    }

    fun primaryHotQueryYears(referenceYear: Int): List<Int> {
        val year = resolveReferenceYear(referenceYear)
        return listOf(year, year - 1)
    }

    fun fallbackHotQueryYear(referenceYear: Int): Int {
        val year = resolveReferenceYear(referenceYear)
        return year - HOT_STRICT_WINDOW_YEARS
    }

    fun needsFallbackHotYear(primaryResults: List<ReleaseItem>, referenceYear: Int): Boolean {
        val year = resolveReferenceYear(referenceYear)
        val validPrimary = primaryResults.filter { (it.year?.toIntOrNull() ?: 0) >= year - 1 }
        return validPrimary.distinctBy { titleDeduplicationKey(it) }.size < HOT_PRIMARY_DISTINCT_TARGET
    }

    fun curateCollectionItems(
        items: List<ReleaseItem>,
        collectionId: String,
        referenceYear: Int = resolveReferenceYear()
    ): List<ReleaseItem> {
        if (items.isEmpty()) return emptyList()
        val year = resolveReferenceYear(referenceYear)
        val uniqueTopics = items.distinctBy { it.topicId }

        val filtered = if (collectionId == HOT_NEW_MOVIES_ID) {
            val strictRecent = uniqueTopics.filter {
                (it.year?.toIntOrNull() ?: 0) >= year - HOT_STRICT_WINDOW_YEARS
            }
            when {
                strictRecent.size >= HOT_STRICT_MIN_ITEMS -> strictRecent
                else -> uniqueTopics.filter {
                    (it.year?.toIntOrNull() ?: 0) >= year - HOT_FALLBACK_WINDOW_YEARS
                }.ifEmpty { uniqueTopics }
            }
        } else {
            uniqueTopics
        }

        val sorted = if (collectionId == HOT_NEW_MOVIES_ID) {
            filtered.sortedWith(
                compareByDescending<ReleaseItem> { !isLegacyAviOrSdRelease(it) }
                    .thenByDescending { (it.year?.toIntOrNull() ?: 0) >= year - 1 }
                    .thenByDescending { it.seeders }
                    .thenByDescending { it.year?.toIntOrNull() ?: 0 }
            )
        } else {
            filtered.sortedWith(
                compareByDescending<ReleaseItem> { !isLegacyAviOrSdRelease(it) }
                    .thenByDescending { it.seeders }
            )
        }

        // Deduplicate multiple rips of the exact same movie so each card on a shelf is a distinct title
        val distinctMovies = sorted.distinctBy { titleDeduplicationKey(it) }
        return (if (distinctMovies.size >= DEDUPE_MIN_DISTINCT_TITLES) distinctMovies else sorted)
            .take(MAX_SHELF_ITEMS)
    }

    fun prioritizeChildForums(
        childForums: List<ForumSection>,
        referenceYear: Int = resolveReferenceYear()
    ): List<ForumSection> {
        if (childForums.size <= 1) return childForums
        val year = resolveReferenceYear(referenceYear)
        return childForums.sortedWith(
            compareByDescending<ForumSection> { child ->
                val title = child.title.lowercase()
                val maxYear = extractMaxYear(title)
                when {
                    title.contains("новинк") || (maxYear != null && maxYear >= year - 1) -> 100
                    maxYear != null && maxYear >= year - 5 -> 90
                    maxYear != null && maxYear >= year - 10 -> 70
                    title.contains("hd") || title.contains("uhd") || title.contains("4k") -> 50
                    else -> 10
                }
            }.thenByDescending { extractMaxYear(it.title) ?: 0 }
        )
    }

    fun normalizeTitleKey(title: String): String {
        return title.lowercase()
            .replace('ё', 'е')
            .replace(Regex("""[^a-zа-я0-9]+"""), " ")
            .trim()
    }

    fun titleDeduplicationKey(item: ReleaseItem): String {
        return normalizeTitleKey(item.cleanTitle).ifEmpty { item.topicId }
    }

    fun isLegacyAviOrSdRelease(item: ReleaseItem): Boolean {
        val t = item.rawTitle.uppercase()
        if (t.contains("1080P") || t.contains("2160P") || t.contains("720P") || t.contains("4K") || t.contains("UHD")) {
            return false
        }
        return t.contains("XVID") || t.contains("DIVX") || t.contains("DVDRIP") ||
            t.contains("DVD5") || t.contains("DVD9") ||
            (t.contains("WEB-DLRIP") && !t.contains("AVC") && !t.contains("HEVC") && !t.contains("H.264") && !t.contains("H.265"))
    }

    private fun extractMaxYear(title: String): Int? =
        yearRegex.findAll(title)
            .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
            .maxOrNull()
}
