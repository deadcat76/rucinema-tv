package com.dlna.rucinema.ui.screens

import com.dlna.rucinema.data.model.ReleaseItem

internal fun ReleaseItem.matchesFilter(filter: String): Boolean {
    val text = "$qualityBadge $rawTitle ${audioBadge.orEmpty()}".lowercase()
    return when (filter) {
        "4K" -> "4k" in text || "2160" in text || "uhd" in text
        else -> text.contains(filter, ignoreCase = true)
    }
}
