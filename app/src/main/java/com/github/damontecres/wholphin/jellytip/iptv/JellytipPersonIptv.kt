package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag

/*
 * Person pages (~/ai/plans/jellytip-search-10x.md, "D"): under the library filmography, an "On IPTV" row of the films and shows
 * the library lacks. What is in it: jellytip/person/PersonCredits.kt. Empty = no row.
 */

@Composable
fun JellytipPersonIptvRow(
    items: List<IptvVodItem>,
    /** The tile a page was opened from: it takes [focus], so Back lands on it. */
    opened: Int?,
    focus: FocusRequester,
    onOpen: (Int, IptvVodItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val back = opened?.let { items.getOrNull(it)?.id }
    IptvVodRowContent(
        title = "On IPTV",
        items = items,
        poster = false,
        heightDp = ROW_HEIGHT_DP,
        onFocusTile = {},
        onOpen = { item -> onOpen(items.indexOfFirst { it.id == item.id }, item) },
        modifier = modifier,
        tileModifier = { item ->
            (if (item.id == back) Modifier.focusRequester(focus) else Modifier).testTag("person-iptv-${item.id}")
        },
    )
}

private const val ROW_HEIGHT_DP = 106
