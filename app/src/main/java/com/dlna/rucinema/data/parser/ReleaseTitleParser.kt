package com.dlna.rucinema.data.parser

data class ParsedReleaseTitle(
    val cleanTitle: String,
    val originalTitle: String?,
    val director: String?,
    val year: String?,
    val countries: String?,
    val genres: String?,
    val qualityBadge: String,
    val audioBadge: String?,
    val seasonEpisodeInfo: String?,
    val isSeries: Boolean
)

object ReleaseTitleParser {

    private val seasonRegex = Regex(
        """(Сезон[ыа]?[:\s]*[\d\-–]+(?:\s*[,/]\s*Серии[:\s]*[\d\-–\sиз]+)?|Серии[:\s]*[\d\-–\sиз]+|Season[s]?[:\s]*[\d\-–]+|\[\d+\s*из\s*\d+\]|\(\d+\s*сери[ияй]\))""",
        RegexOption.IGNORE_CASE
    )
    private val yearRegex = Regex("""\b(19\d{2}|20[0-3]\d)\b""")
    private val bracketRegex = Regex("""\[([^\]]+)]""")
    private val parensRegex = Regex("""\(([^)]+)\)""")

    private val knownCountries = setOf(
        "США", "Россия", "СССР", "Великобритания", "Франция", "Германия", "Италия",
        "Испания", "Канада", "Япония", "Южная Корея", "Корея", "Китай", "Гонконг",
        "Австралия", "Индия", "Швеция", "Дания", "Норвегия", "Бельгия", "Ирландия",
        "Нидерланды", "Польша", "Чехия", "Мексика", "Бразилия", "Аргентина", "Турция"
    )

    private val knownGenres = setOf(
        "фантастика", "фэнтези", "боевик", "триллер", "драма", "комедия", "мелодрама",
        "детектив", "криминал", "ужасы", "приключения", "мультфильм", "аниме", "семейный",
        "биография", "история", "военный", "вестерн", "мюзикл", "спорт", "документальный",
        "нуар", "мистика", "катастрофа"
    )

    fun parse(rawTitle: String): ParsedReleaseTitle {
        val normalized = rawTitle.replace('\u00A0', ' ').trim()

        // Extract season/episode marker if present
        val seasonMatch = seasonRegex.find(normalized)?.value
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()

        // Extract [2024, США, фантастика, боевик, WEB-DL 2160p] blocks
        val bracketBlocks = bracketRegex.findAll(normalized).map { it.groupValues[1] }.toList()
        val mainBracket = bracketBlocks.firstOrNull { yearRegex.containsMatchIn(it) }
            ?: bracketBlocks.lastOrNull()

        var year: String? = null
        val countriesList = mutableListOf<String>()
        val genresList = mutableListOf<String>()

        if (mainBracket != null) {
            year = yearRegex.find(mainBracket)?.value
            val tokens = mainBracket.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            for (token in tokens) {
                val cleanToken = token.trim()
                when {
                    cleanToken == year -> Unit
                    knownCountries.any { cleanToken.equals(it, ignoreCase = true) } ->
                        countriesList.add(cleanToken)
                    knownGenres.any { cleanToken.equals(it, ignoreCase = true) } ->
                        genresList.add(cleanToken.lowercase())
                }
            }
        }
        if (year == null) {
            year = yearRegex.find(normalized)?.value
        }

        // Head before first '(' or '[' usually holds "Русское название / Original Title"
        val cutIndex = normalized.indexOfFirst { it == '(' || it == '[' }
            .takeIf { it > 0 } ?: normalized.length
        val headPart = normalized.substring(0, cutIndex)
            .replace(seasonRegex, "")
            .trim()
            .trimEnd('/', '-', '–', ':')
            .trim()

        val titleSegments = headPart.split(" / ")
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("Сезон", ignoreCase = true) && !it.startsWith("Серии", ignoreCase = true) }

        val cleanTitle = titleSegments.firstOrNull()?.ifBlank { normalized } ?: normalized
        val originalTitle = titleSegments.drop(1)
            .firstOrNull { seg -> seg.any { it in 'A'..'Z' || it in 'a'..'z' } }
            ?: titleSegments.getOrNull(1)

        // Director is typically inside the first parentheses right after the title
        val afterHead = normalized.substring(cutIndex)
        val firstParen = parensRegex.find(afterHead)?.groupValues?.getOrNull(1)?.trim()
        val director = firstParen?.takeIf {
            !it.contains("сери", ignoreCase = true) &&
                !it.contains("сезон", ignoreCase = true) &&
                !it.equals("HDRezka", ignoreCase = true) &&
                !it.equals("LostFilm", ignoreCase = true) &&
                it.length in 3..80
        }

        val qualityBadge = detectQualityBadge(normalized)
        val audioBadge = detectAudioBadge(normalized)
        val isSeries = seasonMatch != null ||
            normalized.contains("Сезон", ignoreCase = true) ||
            normalized.contains("Серии:", ignoreCase = true) ||
            Regex("""\[\d+\s*из\s*\d+]""").containsMatchIn(normalized)

        return ParsedReleaseTitle(
            cleanTitle = cleanTitle,
            originalTitle = originalTitle,
            director = director,
            year = year,
            countries = countriesList.take(3).joinToString(", ").ifBlank { null },
            genres = genresList.take(3).joinToString(", ").ifBlank { null },
            qualityBadge = qualityBadge,
            audioBadge = audioBadge,
            seasonEpisodeInfo = seasonMatch,
            isSeries = isSeries
        )
    }

    fun detectQualityBadge(text: String): String {
        val upper = text.uppercase()
        val resolution = when {
            upper.contains("2160P") || upper.contains("4K") || upper.contains("UHD") -> "4K UHD"
            upper.contains("1080P") || upper.contains("1080I") -> "1080p"
            upper.contains("720P") -> "720p"
            upper.contains("BDRIP") || upper.contains("BDREMUX") || upper.contains("BLU-RAY") -> "Blu-Ray"
            upper.contains("WEB-DL") || upper.contains("WEBRIP") -> "WEB-DL"
            upper.contains("DVDRIP") || upper.contains("DVD5") || upper.contains("DVD9") -> "DVD"
            else -> "HD"
        }
        val hdr = when {
            upper.contains("DOLBY VISION") || Regex("""\bDV\b""").containsMatchIn(upper) -> "DV"
            upper.contains("HDR10+") -> "HDR10+"
            Regex("""\bHDR(?:10)?\b""").containsMatchIn(upper) -> "HDR"
            else -> null
        }
        return if (hdr != null && !resolution.contains(hdr)) "$resolution • $hdr" else resolution
    }

    fun detectAudioBadge(text: String): String? {
        return when {
            Regex("""\bDub\b|Дубляж|Дублирован""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Дубляж"
            text.contains("HDRezka", ignoreCase = true) -> "HDRezka"
            text.contains("LostFilm", ignoreCase = true) -> "LostFilm"
            text.contains("Кубик в Кубе", ignoreCase = true) || text.contains("Kubik", ignoreCase = true) -> "Кубик в Кубе"
            text.contains("Red Head Sound", ignoreCase = true) || text.contains("RHS", ignoreCase = true) -> "RHS"
            text.contains("TVShows", ignoreCase = true) -> "TVShows"
            text.contains("AlexFilm", ignoreCase = true) -> "AlexFilm"
            text.contains("NewStudio", ignoreCase = true) -> "NewStudio"
            text.contains("Jaskier", ignoreCase = true) -> "Яскъер"
            text.contains("Anilibria", ignoreCase = true) -> "AniLibria"
            Regex("""\bMVO\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Многоголосый"
            Regex("""\bDVO\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Двухголосый"
            Regex("""\bAVO\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Авторский"
            Regex("""\bSub\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Субтитры"
            else -> null
        }
    }
}
