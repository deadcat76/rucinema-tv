package com.dlna.rucinema.data

import com.dlna.rucinema.data.model.ReleaseItem

internal class RecentCache<V>(private val limit: Int) {
    private val entries = LinkedHashMap<String, V>(16, 0.75f, true)

    @Synchronized operator fun get(id: String): V? = entries[id]

    @Synchronized operator fun set(id: String, value: V) {
        entries[id] = value
        if (entries.size > limit) entries.remove(entries.keys.first())
    }

    @Synchronized fun snapshot() = entries.values.toList()
}

internal class GuestCatalog {
    private val index = RecentCache<ReleaseItem>(1800)

    fun add(item: ReleaseItem) { index[item.topicId] = item }

    private fun normalize(text: String) = text.lowercase().replace('ё', 'е')
        .replace(RegexPunctuation, " ").trim()

    fun search(query: String): List<ReleaseItem> {
        val tokens = normalize(query).split(' ').filter(String::isNotBlank)
        if (tokens.isEmpty()) return emptyList()
        return index.snapshot().filter { item ->
            val text = normalize(listOfNotNull(item.cleanTitle, item.rawTitle, item.originalTitle,
                item.genres, item.countries, item.year).joinToString(" "))
            tokens.all { it in text }
        }.sortedByDescending { it.seeders }.take(50)
    }

    private companion object {
        val RegexPunctuation = Regex("""[^\p{L}\p{N}]+""")
    }
}
