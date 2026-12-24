@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.github.damontecres.wholphin.jellytip.person

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.jellytipRowBleed
import com.github.damontecres.wholphin.jellytip.jellytipRowPadding
import com.github.damontecres.wholphin.jellytip.search.PosterTile
import com.github.damontecres.wholphin.jellytip.search.SearchResult
import com.github.damontecres.wholphin.jellytip.search.getPage
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily

/** "Available" / "Not available (12)": above the row titles, on their line. */
@Composable
fun PersonSectionHeading(
    text: String,
    modifier: Modifier = Modifier,
) = Text(
    text,
    color = JellytipPalette.Vanilla,
    fontFamily = JellytipFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 20.sp,
    lineHeight = 24.sp,
    maxLines = 1,
    modifier = modifier.padding(start = JellytipLayout.RowInset).semantics { heading() },
)

/**
 * The titles that are nowhere here, or a line while that is not known yet. Search's own cards, quieter: OK opens Search's page for
 * the title, where it is requested. Without [PersonCredits.canGet] OK does nothing.
 */
@Composable
fun JellytipPersonMissing(
    credits: PersonCredits,
    requests: Map<String, RequestState>,
    /** The card a page was opened from: it takes [focus], so Back lands on it. */
    opened: Int?,
    focus: FocusRequester,
    onOpen: (Int, SearchResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (credits.missing.isEmpty()) {
        Text(
            PersonWords.CHECKING,
            color = JellytipPalette.Vanilla.copy(alpha = JellytipLayout.TEXT_ALPHA),
            fontFamily = JellytipFontFamily,
            fontSize = JellytipLayout.Body,
            maxLines = 1,
            modifier = modifier.padding(start = JellytipLayout.RowInset, bottom = JellytipLayout.PageBottom).testTag("person-checking"),
        )
        return
    }
    // Down comes in on the card that had the focus last, else on this one
    val entry = remember { FocusRequester() }
    val entryAt = (opened ?: 0).coerceIn(credits.missing.indices)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = modifier.padding(bottom = JellytipLayout.PageBottom)) {
        PersonSectionHeading(PersonWords.missing(credits.missingTotal, credits.missing.size))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(JellytipLayout.TileGap),
            contentPadding = jellytipRowPadding(16.dp, JellytipLayout.FocusRoom),
            modifier = Modifier.jellytipRowBleed().fillMaxWidth().focusRestorer(entry).focusGroup(),
        ) {
            itemsIndexed(credits.missing, key = { _, r -> r.key }) { i, r ->
                PosterTile(
                    url = r.posterUrl,
                    title = r.title,
                    line = PersonWords.line(r),
                    word = PersonWords.word(credits.canGet, r, r.getPage()?.title?.let { requests[it.key] }),
                    modifier =
                        Modifier
                            .then(if (i == entryAt) Modifier.focusRequester(entry) else Modifier)
                            .then(if (i == opened) Modifier.focusRequester(focus) else Modifier)
                            .testTag("person-missing-${r.key}"),
                    onHold = null,
                    onClick = { if (credits.canGet) onOpen(i, r) },
                    quiet = true,
                )
            }
        }
    }
}
