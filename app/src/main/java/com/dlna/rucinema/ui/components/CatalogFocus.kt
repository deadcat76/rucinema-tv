package com.dlna.rucinema.ui.components

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester

internal val LocalDetailsVisible = compositionLocalOf { false }

// Saved inside the keyed LazyRow / LazyGrid item, so duplicate titles in different
// shelves and visits to the fullscreen player retain the correct origin.
@Composable
internal fun rememberDetailsOrigin(): Pair<FocusRequester, () -> Unit> {
    val requester = remember { FocusRequester() }
    var requested by rememberSaveable { mutableStateOf(false) }
    val visible = LocalDetailsVisible.current
    LaunchedEffect(visible) {
        if (!visible && requested) {
            withFrameNanos { }
            requester.requestFocus()
            requested = false
        }
    }
    return requester to { requested = true }
}
