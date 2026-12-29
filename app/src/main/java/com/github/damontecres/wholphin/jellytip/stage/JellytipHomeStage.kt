package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.BakedGradient
import com.github.damontecres.wholphin.jellytip.home.jellytipBakedGradients
import com.github.damontecres.wholphin.jellytip.household.JellytipWatchingAs
import com.github.damontecres.wholphin.jellytip.jellytipBottomFade
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily

/** Everything the full-screen stage draws; null / empty = left out. */
data class HomeStageModel(
    val pick: StageModel,
    /** "Ana saw it · Seen by Bo". */
    val seen: String? = null,
    val playLabel: String = "Play",
    /** null = My list is not available for this pick. */
    val myListOn: Boolean? = null,
    val hasTrailer: Boolean = false,
    /** The signed-in person's name. */
    val person: String? = null,
    val canSwitch: Boolean = true,
    /** null = not loaded yet. */
    val entries: List<HomeStageEntry>? = null,
    /** Everything that can be in progress has answered: only then a count is said. */
    val counted: Boolean = true,
    val pictures: Map<String, String?> = emptyMap(),
)

class HomeStageActions(
    val onPlay: () -> Unit = {},
    val onDetails: () -> Unit = {},
    val onMyList: () -> Unit = {},
    val onMore: () -> Unit = {},
    val onTrailer: () -> Unit = {},
    val onMovieNight: () -> Unit = {},
    val onSwitch: () -> Unit = {},
    val onEntry: (String) -> Unit = {},
    val onEntryLong: (String) -> Unit = {},
)

private object HomeStageSizes {
    /** The panel starts under the app's clock (top right, down to 52 dp). */
    val PanelTop = 60.dp
    val PanelW = 320.dp
    val Bottom = 28.dp
    val TextW = 460.dp
    val ButtonH = 40.dp
    val EntryH = 84.dp
    val EntryGap = 8.dp
    val PictureW = 86.dp
}

/**
 * Home's first screen (version B, Ricki 26-Dec): tonight's pick over the whole picture, its buttons, and on the right whose
 * Home this is with everything that person has started. Down goes to the rows, which are where they were.
 *
 * Laid out in the page's own box: [start] is the page's left line and [end] what the panel stays off its right edge. Every way
 * out of a button is written down: the rows are still composed behind this screen, and a search by distance would find them.
 */
@Composable
internal fun JellytipHomeStage(
    model: HomeStageModel,
    actions: HomeStageActions,
    /** On the button used last: Back lands here. */
    backRequester: FocusRequester,
    /** Always Play: first focus and Up from the rows. */
    playRequester: FocusRequester,
    lastButton: String,
    onButtonFocused: (String) -> Unit,
    /** Read at the moment focus asks: a hidden stage takes none. */
    mayFocus: () -> Boolean,
    /** What Down from the bottom goes to. */
    rowsDown: () -> FocusRequester,
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    end: Dp = 0.dp,
) {
    // A fresh list waits while focus is on an entry it no longer has
    var heldEntry by remember { mutableStateOf<String?>(null) }
    val kept = remember { arrayOf<List<HomeStageEntry>>(emptyList()) }
    val entries = HomeStageRules.keep(kept[0], model.entries.orEmpty(), heldEntry) { it.key }
    kept[0] = entries

    val shown =
        listOfNotNull(
            HomeStageRules.PLAY,
            HomeStageRules.DETAILS,
            HomeStageRules.MYLIST.takeIf { model.myListOn != null },
            HomeStageRules.MORE,
            HomeStageRules.TRAILER.takeIf { model.hasTrailer },
        )
    val list = rememberLazyListState(initialFirstVisibleItemIndex = remember { entries.indexOfFirst { HomeStageRules.entryButton(it.key) == lastButton }.coerceAtLeast(0) })
    // The way into a scrolled list: its first entry may not be composed, and a request to it does nothing
    val firstShown by remember { derivedStateOf { list.firstVisibleItemIndex } }
    // A fresh list sorts by last watched: the entry under the remote can move far, and the list goes with it
    val heldAt = entries.indexOfFirst { it.key == heldEntry }
    val heldWas = remember { arrayOf<Pair<String?, Int>>(null to -1) }
    LaunchedEffect(heldEntry, heldAt) {
        val (key, at) = heldWas[0]
        heldWas[0] = heldEntry to heldAt
        if (heldAt >= 0 && key == heldEntry && at != heldAt) list.scrollToItem(heldAt)
    }
    val target = HomeStageRules.backTo(lastButton, shown + HomeStageRules.MOVIE_NIGHT + listOfNotNull(HomeStageRules.SWITCH.takeIf { model.canSwitch }) + entries.map { HomeStageRules.entryButton(it.key) })
    val movieNight = remember { FocusRequester() }
    val switch = remember { FocusRequester() }
    val firstEntry = remember { FocusRequester() }
    val lastLeft = remember { FocusRequester() }
    val panel =
        when {
            entries.isNotEmpty() -> firstEntry
            model.canSwitch -> switch
            else -> FocusRequester.Cancel
        }

    fun Modifier.button(id: String): Modifier =
        this
            .focusProperties { canFocus = mayFocus() }
            .let { m -> if (id == target) m.focusRequester(backRequester) else m }
            .onFocusChanged { if (it.hasFocus) onButtonFocused(id) }
            .testTag("home-stage-$id")

    Box(modifier.fillMaxSize().testTag("home-stage")) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.align(Alignment.TopStart).padding(start = start, top = 24.dp),
        ) {
            Text(
                "Tonight",
                color = StageTokens.Ivory,
                fontFamily = JellytipFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                style = TextStyle(shadow = StageTokens.shadow),
            )
            StageButton(
                text = "Movie night",
                icon = JtIcons.MovieNight,
                onClick = actions.onMovieNight,
                modifier =
                    Modifier
                        .focusRequester(movieNight)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = playRequester
                            right = if (model.canSwitch) switch else panel
                        }.button(HomeStageRules.MOVIE_NIGHT),
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = start, bottom = HomeStageSizes.Bottom),
        ) {
            PickText(model)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 6.dp).focusGroup(),
            ) {
                fun Modifier.left(id: String): Modifier =
                    this
                        .focusProperties {
                            up = movieNight
                            down = rowsDown()
                            if (id == shown.last()) right = panel
                        }.let { m -> if (id == shown.last()) m.focusRequester(lastLeft) else m }
                        .button(id)
                StageButton(model.playLabel, JtIcons.Play, actions.onPlay, Modifier.focusRequester(playRequester).left(HomeStageRules.PLAY), onLongClick = actions.onDetails)
                StageButton("Details", JtIcons.Info, actions.onDetails, Modifier.left(HomeStageRules.DETAILS))
                model.myListOn?.let { on ->
                    StageButton("My list", if (on) JtIcons.Check else JtIcons.Add, actions.onMyList, Modifier.left(HomeStageRules.MYLIST), description = if (on) "Remove from My list" else "Add to My list")
                }
                StageButton(null, JtIcons.More, actions.onMore, Modifier.left(HomeStageRules.MORE), description = "More picks for tonight")
                // Last: it comes once a trailer is found, and nothing may shift under focus
                if (model.hasTrailer) StageButton(null, JtIcons.Trailer, actions.onTrailer, Modifier.left(HomeStageRules.TRAILER), description = "Trailer with sound")
            }
        }
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = HomeStageSizes.PanelTop, bottom = 24.dp, end = end)
                    .width(HomeStageSizes.PanelW)
                    .fillMaxHeight()
                    .background(StageTokens.Void.copy(alpha = 0.86f), RoundedCornerShape(10.dp))
                    .border(1.dp, StageTokens.Hairline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                // The name has all the room the button leaves
                Box(Modifier.weight(1f).height(32.dp), contentAlignment = Alignment.CenterStart) { JellytipWatchingAs(model.person) }
                if (model.canSwitch) {
                    StageButton(
                        text = "Switch",
                        icon = null,
                        onClick = actions.onSwitch,
                        height = 32.dp,
                        description = "Switch profile",
                        modifier =
                            Modifier
                                .focusRequester(switch)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    left = movieNight
                                    right = FocusRequester.Cancel
                                    down = if (entries.isNotEmpty()) firstEntry else rowsDown()
                                }.button(HomeStageRules.SWITCH),
                    )
                }
            }
            Text(
                HomeStageRules.panelLine(model.entries?.takeIf { model.counted }?.let { entries.size }),
                color = StageTokens.InkSecondary,
                fontFamily = JellytipFontFamily,
                fontSize = 13.sp,
                maxLines = 1,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
            )
            LazyColumn(
                state = list,
                verticalArrangement = Arrangement.spacedBy(HomeStageSizes.EntryGap),
                contentPadding = PaddingValues(top = 4.dp, bottom = 10.dp),
                modifier = Modifier.fillMaxWidth().weight(1f).jellytipBottomFade(list).focusGroup(),
            ) {
                itemsIndexed(entries, key = { _, e -> e.key }) { i, e ->
                    EntryCard(
                        e = e,
                        picture = model.pictures[e.key],
                        onClick = { actions.onEntry(e.key) },
                        onLongClick = { actions.onEntryLong(e.key) },
                        modifier =
                            Modifier
                                .let { m -> if (i == firstShown.coerceAtMost(entries.lastIndex)) m.focusRequester(firstEntry) else m }
                                .focusProperties {
                                    if (i == 0) up = if (model.canSwitch) switch else FocusRequester.Cancel
                                    if (i == entries.lastIndex) down = rowsDown()
                                    left = lastLeft
                                    right = FocusRequester.Cancel
                                }.onFocusChanged {
                                    if (it.hasFocus) heldEntry = e.key else if (heldEntry == e.key) heldEntry = null
                                }.button(HomeStageRules.entryButton(e.key)),
                    )
                }
            }
        }
    }
}

@Composable
private fun PickText(model: HomeStageModel) {
    val p = model.pick
    val shadow = TextStyle(shadow = StageTokens.shadow)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.widthIn(max = HomeStageSizes.TextW)) {
        model.seen?.let {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                JtIcon(JtIcons.Watch, tint = StageTokens.InkSecondary, size = 16.dp)
                Text(it, color = StageTokens.Ivory.copy(alpha = 0.85f), fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, style = shadow, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("home-stage-seen"))
            }
        }
        Text(
            p.title,
            color = StageTokens.Ivory,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = StageTokens.TITLE,
            lineHeight = StageTokens.TITLE * 1.05f,
            style = shadow,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val ends = p.meta.firstOrNull { it.startsWith("Ends at") }
        val facts = p.meta + listOfNotNull(p.genres.take(2).joinToString(", ").takeIf { it.isNotEmpty() }, p.source)
        if (facts.isNotEmpty()) {
            Text(
                buildAnnotatedString {
                    facts.forEachIndexed { i, f ->
                        if (i > 0) append("  ·  ")
                        if (f == ends) withStyle(SpanStyle(color = StageTokens.Gold, fontWeight = FontWeight.SemiBold)) { append(f) } else append(f)
                    }
                },
                color = StageTokens.Ivory.copy(alpha = 0.78f),
                fontFamily = JellytipFontFamily,
                fontSize = 14.sp,
                style = shadow,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        (p.overview ?: p.reason)?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                color = StageTokens.Ivory.copy(alpha = 0.88f),
                fontFamily = JellytipFontFamily,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                style = shadow,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A button of the stage: [text] with an icon, or the icon alone (then [description] says what it does). */
@Composable
private fun StageButton(
    text: String?,
    icon: JtIconData?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = HomeStageSizes.ButtonH,
    description: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = JellytipSurfaceFocus.colors(container = StageTokens.Panel),
        border = JellytipSurfaceFocus.border(shape),
        scale = JellytipSurfaceFocus.scale(),
        modifier = modifier.height(height).let { m -> if (description != null) m.semantics { contentDescription = description } else m },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = if (text == null) 11.dp else 14.dp),
        ) {
            icon?.let { JtIcon(it, size = 18.dp) }
            text?.let { Text(it, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1) }
        }
    }
}

@Composable
private fun EntryCard(
    e: HomeStageEntry,
    picture: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = JellytipSurfaceFocus.colors(),
        border = JellytipSurfaceFocus.border(shape),
        scale = JellytipSurfaceFocus.scale(row = true),
        modifier = modifier.fillMaxWidth().height(HomeStageSizes.EntryH),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize().padding(8.dp)) {
            Box(Modifier.size(HomeStageSizes.PictureW, HomeStageSizes.PictureW * 9 / 16).clip(RoundedCornerShape(5.dp)).background(Color(0xFF1B1B20))) {
                if (picture != null) AsyncImage(model = picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                e.progress?.let { p ->
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.6f)))
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(p).height(3.dp).background(StageTokens.Jelly))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(e.title, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                e.line?.let { Text(it, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                val time = listOfNotNull(e.left, e.endsAt)
                if (time.isNotEmpty()) {
                    Text(time.joinToString(" · "), fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The full-screen stage's shade over any picture: a thin one at the top, and dark from the middle down where the text sits. */
@Composable
internal fun JellytipHomeStageScrim(modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().jellytipBakedGradients(key = { 0 }) { size, _ ->
            listOf(
                BakedGradient(
                    Brush.verticalGradient(
                        0f to StageTokens.Void.copy(alpha = 0.72f),
                        0.17f to StageTokens.Void.copy(alpha = 0.10f),
                        0.38f to StageTokens.Void.copy(alpha = 0.10f),
                        0.58f to StageTokens.Void.copy(alpha = 0.86f),
                        0.70f to StageTokens.Void,
                        1f to StageTokens.Void,
                    ),
                    size,
                ),
            )
        },
    )
}
