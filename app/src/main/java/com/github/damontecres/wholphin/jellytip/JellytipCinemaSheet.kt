package com.github.damontecres.wholphin.jellytip

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate
import com.github.damontecres.wholphin.ui.FontAwesome
import com.github.damontecres.wholphin.ui.components.DialogFocus
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay
import java.util.Locale

/** Which section of the [JellytipCinemaSheet] a row sits in. */
enum class JellytipSheetGroup { VIEWER, ADMIN }

/**
 * One line of the [JellytipCinemaSheet]: a label on the left, a quiet [hint] on the right.
 *
 * @param id a [JellytipCinemaSheetModel.Id] (decides the group); page-specific lines use [JellytipCinemaSheetModel.Id.PAGE]
 * @param content draws the label instead of [label] (a page's own DialogItem headline); [label] is still the line's name
 * @param dismissOnClick false = the sheet stays open under a follow-up picker (version, tracks, delete confirm, play with)
 */
class JellytipSheetRow(
    val id: String,
    val label: String,
    val hint: String? = null,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val dismissOnClick: Boolean = true,
    val content: (@Composable () -> Unit)? = null,
    /** A page's own leading icon; null = the glyph for [id]. */
    val leading: (@Composable BoxScope.() -> Unit)? = null,
    /** Drawn at the end of the line (a channel's quality), in place of [hint]. */
    val trailing: (@Composable () -> Unit)? = null,
    /** Set (and unique) in a sheet whose lines come and go while it is open: focus then stays on the line, not on its place. */
    val key: Any? = null,
    val onClick: () -> Unit,
) {
    val group: JellytipSheetGroup get() = JellytipCinemaSheetModel.groupOf(id)
}

/** Pure (unit tested): row ids, the viewer / admin grouping and the hint words. No Compose, no resources. */
object JellytipCinemaSheetModel {
    object Id {
        /** A page's own line (Details, Discover, Recommend to…, Prev / Next episode, Play double feature). */
        const val PAGE = "page"
        const val PLAY = "play"
        const val PLAY_FROM_START = "play-from-start"
        const val DETAILS = "details"
        const val MY_LIST = "my-list"
        const val WATCHED = "watched"
        const val LIKE = "like"
        const val NOT_FOR_ME = "not-for-me"
        const val NOT_INTERESTED = "not-interested"
        const val PLAY_OTHER = "play-other"
        const val PLAY_DOUBLE = "play-double"
        const val PREV_EPISODE = "prev-episode"
        const val NEXT_EPISODE = "next-episode"
        const val SHUFFLE = "shuffle"
        const val AUDIO = "audio"
        const val SUBTITLE_TRACK = "subtitle-track"
        const val VERSION = "version"
        const val ADD_TO_QUEUE = "add-to-queue"
        const val REMOVE_FROM_PLAYLIST = "remove-from-playlist"
        const val ADD_TO_PLAYLIST = "add-to-playlist"
        const val REMOVE_CONTINUE_WATCHING = "remove-continue-watching"
        const val REMOVE_NEXT_UP = "remove-next-up"
        const val GO_TO_ALBUM = "go-to-album"
        const val GO_TO_ARTIST = "go-to-artist"
        const val GO_TO_SERIES = "go-to-series"
        const val CLEAR_TRACKS = "clear-tracks"
        const val PLAY_WITH = "play-with"
        const val PROVIDER = "provider"

        // Library admin
        const val FIND_SUBTITLES = "find-subtitles"
        const val SEASON_SUBTITLES = "season-subtitles"
        const val CHANGE_STILL = "change-still"
        const val MEDIA_INFO = "media-info"
        const val SEND_MEDIA_INFO = "send-media-info"
        const val DELETE = "delete"
    }

    /** The Font Awesome (solid) glyph in front of a line; page lines and "go to" lines get an arrow. */
    fun glyph(id: String): String =
        when (id) {
            Id.PLAY -> "\uf04b"
            Id.PLAY_FROM_START -> "\uf2ea"
            Id.DETAILS -> "\uf05a"
            Id.MY_LIST -> "\uf067"
            Id.WATCHED -> "\uf06e"
            Id.LIKE -> "\uf164"
            Id.NOT_FOR_ME -> "\uf165"
            Id.NOT_INTERESTED -> "\uf05e"
            Id.PLAY_OTHER -> "\uf0ec"
            Id.PLAY_DOUBLE -> "\uf008"
            Id.PREV_EPISODE -> "\uf048"
            Id.NEXT_EPISODE -> "\uf051"
            Id.SHUFFLE -> "\uf074"
            Id.AUDIO -> "\uf028"
            Id.SUBTITLE_TRACK -> "\uf20a"
            Id.VERSION -> "\uf0c5"
            Id.ADD_TO_QUEUE -> "\uf03a"
            Id.REMOVE_FROM_PLAYLIST -> "\uf00d"
            Id.ADD_TO_PLAYLIST -> "\uf03a"
            Id.REMOVE_CONTINUE_WATCHING -> "\uf00d"
            Id.REMOVE_NEXT_UP -> "\uf00d"
            Id.CLEAR_TRACKS -> "\uf2ea"
            Id.PLAY_WITH -> "\uf35d"
            Id.FIND_SUBTITLES -> "\uf20a"
            Id.SEASON_SUBTITLES -> "\uf20a"
            Id.CHANGE_STILL -> "\uf03e"
            Id.MEDIA_INFO -> "\uf05a"
            Id.SEND_MEDIA_INFO -> "\uf1d8"
            Id.DELETE -> "\uf2ed"
            else -> "\uf061"
        }

    const val VIEWER_TITLE = "Viewer actions"
    const val ADMIN_TITLE = "Library admin"

    private val ADMIN_IDS =
        setOf(Id.FIND_SUBTITLES, Id.SEASON_SUBTITLES, Id.CHANGE_STILL, Id.MEDIA_INFO, Id.SEND_MEDIA_INFO, Id.DELETE)

    fun groupOf(id: String): JellytipSheetGroup = if (id in ADMIN_IDS) JellytipSheetGroup.ADMIN else JellytipSheetGroup.VIEWER

    data class Section<T>(
        val title: String,
        val group: JellytipSheetGroup,
        val rows: List<T>,
    )

    /**
     * The sheet's sections, in order. An admin sees "Viewer actions" then "Library admin"; anyone else sees one "Viewer
     * actions" section holding every line they were given (a non-admin who may delete keeps Delete: no line is ever dropped
     * here, the builders already leave out what a person may not do). Delete always comes last. Empty sections are left out.
     */
    fun <T> sections(
        rows: List<T>,
        idOf: (T) -> String,
        isAdmin: Boolean,
    ): List<Section<T>> {
        val deleteLast: (List<T>) -> List<T> = { list -> list.filterNot { idOf(it) == Id.DELETE } + list.filter { idOf(it) == Id.DELETE } }
        return if (isAdmin) {
            listOf(
                Section(VIEWER_TITLE, JellytipSheetGroup.VIEWER, rows.filter { groupOf(idOf(it)) == JellytipSheetGroup.VIEWER }),
                Section(ADMIN_TITLE, JellytipSheetGroup.ADMIN, deleteLast(rows.filter { groupOf(idOf(it)) == JellytipSheetGroup.ADMIN })),
            )
        } else {
            listOf(Section(VIEWER_TITLE, JellytipSheetGroup.VIEWER, deleteLast(rows)))
        }.filter { it.rows.isNotEmpty() }
    }

    fun sections(
        rows: List<JellytipSheetRow>,
        isAdmin: Boolean,
    ): List<Section<JellytipSheetRow>> = sections(rows, { it.id }, isAdmin)

    /** "0:00", "42:07", "1:02:03" (a resume / start point). */
    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0L) / 1000L)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
    }

    /** "14.2 GB", "820 MB"; null for an unknown or empty size (the hint is then left out). */
    fun fileSize(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        val gb = bytes / 1_000_000_000.0
        return if (gb >= 1.0) String.format(Locale.US, "%.1f GB", gb) else String.format(Locale.US, "%d MB", (bytes / 1_000_000L).coerceAtLeast(1L))
    }

    /** "3 versions" / "1 track"; null below [min]. */
    fun count(
        n: Int,
        one: String,
        many: String,
        min: Int = 1,
    ): String? = if (n < min) null else "$n ${if (n == 1) one else many}"

    /** The hint of a title-menu line: where Resume picks up, "0:00" for Play from start; nothing for the others. */
    fun titleMenuHint(
        id: String,
        inProgress: Boolean,
        positionMs: Long,
    ): String? =
        when (id) {
            Id.PLAY -> if (inProgress && positionMs > 0L) clock(positionMs) else null
            Id.PLAY_FROM_START -> clock(0L)
            else -> null
        }
}

private object SheetTokens {
    val Scrim = Color(0xB808080A)
    val Panel = Color(0xF0141418)
    val BorderElevated = Color(0x24FFFFFF)
    val Hairline = Color(0x14FFFFFF)
    val Ink = Color(0xFFF2F0EC)
    val InkSecondary = Color(0xA3F2F0EC)
    val Muted = Color(0x8CF2F0EC)
    val Danger = Color(0xFFF87171)
    /** Red and quiet text on the Warm Ivory focus fill (the dark-page red is unreadable on it). */
    val DangerOnFocus = Color(0xFFB91C1C)
    val HintOnFocus = JellytipSurfaceFocus.Ink.copy(alpha = 0.64f)
}

/**
 * System 2030 Unified CinemaSheet (TV): a right-anchored obsidian panel (~32% of the width, rounded) over a dim scrim, with
 * the title and a close button, then "Viewer actions" and (admins) "Library admin". Each line is a label with a quiet hint
 * on the right; destructive lines are red. Focus starts on the first line; Up / Down move and wrap at the ends; Back closes (the page's ⋯ button
 * takes focus back, see JellytipDetailsBlock).
 *
 * The page behind is dimmed by the scrim (no cross-window blur on TV).
 *
 * @param waitToLoad opened by a long press: lines ignore OK for ~1 s (or until OK is released) so the held key cannot pick one
 */
@Composable
fun JellytipCinemaSheet(
    title: String,
    rows: List<JellytipSheetRow>,
    onDismissRequest: () -> Unit,
    subtitle: String? = null,
    waitToLoad: Boolean = false,
) {
    val isAdmin by rememberIsJellytipAdmin()
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        JellytipCinemaSheetContent(
            title = title,
            rows = rows,
            onDismissRequest = onDismissRequest,
            isAdmin = isAdmin,
            subtitle = subtitle,
            waitToLoad = waitToLoad,
        )
    }
}

/** The sheet without its window (shots, previews). */
@Composable
internal fun JellytipCinemaSheetContent(
    title: String,
    rows: List<JellytipSheetRow>,
    onDismissRequest: () -> Unit,
    isAdmin: Boolean,
    subtitle: String? = null,
    waitToLoad: Boolean = false,
    /** The heading over the lines everybody has. */
    viewerTitle: String = JellytipCinemaSheetModel.VIEWER_TITLE,
    titleLines: Int = 1,
) {
    var waiting by remember { mutableStateOf(waitToLoad) }
    if (waitToLoad) {
        LaunchedEffect(Unit) {
            // a long press that opened the sheet must not also pick its first line (as DialogPopup)
            delay(1000)
            waiting = false
        }
    }
    val sections = remember(rows, isAdmin) { JellytipCinemaSheetModel.sections(rows, isAdmin) }
    val first = remember { FocusRequester() }
    val last = remember { FocusRequester() }
    // First focus and the wrap ends skip disabled lines (a disabled first line would leave the sheet with no focus)
    val ordered = sections.flatMap { it.rows }.filter { it.enabled }
    val firstRow = ordered.firstOrNull()
    val lastRow = ordered.lastOrNull()
    // A sheet with keyed lines (the sport sheet) can change while it is open: when the focused line goes, the nearest one left
    // takes the focus. The other sheets never change and keep out of this.
    val keys = if (rows.any { it.key != null }) ordered.map { it.key ?: it.label } else emptyList()
    val focus = remember { DialogFocus() }
    val requesters = remember { HashMap<Any, FocusRequester>() }
    val lostAt = remember(keys) { focus.lostAt(keys) }
    // Nothing to press (a game of tomorrow, before the answers arrive, or between two of them): the first line that arrives takes the focus
    var nothingYet by remember { mutableStateOf(firstRow == null) }
    LaunchedEffect(keys) {
        if (keys.isEmpty()) {
            nothingYet = true
            return@LaunchedEffect
        }
        if (nothingYet) {
            // Answers can arrive one by one: only done once a line really has the focus
            withFrameNanos { }
            if (first.tryRequestFocus()) nothingYet = false
            return@LaunchedEffect
        }
        val at = lostAt ?: return@LaunchedEffect
        val to = keys.getOrNull(at.coerceAtMost(keys.lastIndex)) ?: return@LaunchedEffect
        withFrameNanos { }
        requesters[to]?.tryRequestFocus()
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        first.tryRequestFocus()
    }
    val panelShape = RoundedCornerShape(24.dp)
    Box(
        Modifier
            .fillMaxSize()
            .background(SheetTokens.Scrim)
            .onKeyEvent { e ->
                // a released OK / Enter ends the long-press guard early (as DialogPopup)
                val code = e.nativeKeyEvent.keyCode
                if (e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_UP &&
                    (code == android.view.KeyEvent.KEYCODE_ENTER || code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    waiting = false
                }
                false
            }.testTag("cinemasheet-scrim"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier =
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(10.dp)
                    .fillMaxHeight()
                    .fillMaxWidth(0.32f)
                    .jellytipEnter(rise = 0.dp)
                    .shadow(24.dp, panelShape)
                    .clip(panelShape)
                    .background(SheetTokens.Panel)
                    .border(1.dp, SheetTokens.BorderElevated, panelShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("cinemasheet"),
        ) {
            // Header: title (+ quiet subtitle) and the close button, over a hairline
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = SheetTokens.Ink,
                        fontFamily = JellytipFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = titleLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                    subtitle?.let {
                        Text(it, color = SheetTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                CloseButton(onDismissRequest)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(SheetTokens.Hairline))
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).testTag("cinemasheet-body"),
            ) {
                sections.forEach { section ->
                    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        Text(
                            text = if (section.group == JellytipSheetGroup.VIEWER) viewerTitle else section.title,
                            color = SheetTokens.Muted,
                            fontFamily = JellytipFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                        section.rows.forEachIndexed { place, row ->
                            androidx.compose.runtime.key(row.key ?: place) {
                            SheetRow(
                                row = row,
                                onClick = {
                                    if (!waiting) {
                                        // an OK picked in a dialog is an explicit OK (dialog keys skip the activity)
                                        JellytipNavGate.markOk()
                                        if (row.dismissOnClick) onDismissRequest()
                                        row.onClick()
                                    }
                                },
                                modifier =
                                    Modifier
                                        .let { m -> if (row === firstRow) m.focusRequester(first) else m }
                                        .let { m -> if (row === lastRow && lastRow !== firstRow) m.focusRequester(last) else m }
                                        // A line that does nothing (a channel before its time) is no stop for the D-pad
                                        .focusProperties { canFocus = row.enabled }
                                        .let { m ->
                                            val k = row.key ?: return@let m
                                            m
                                                .focusRequester(requesters.getOrPut(k) { FocusRequester() })
                                                .onFocusChanged { if (it.hasFocus) focus.on(k, keys.indexOf(k)) }
                                        }
                                        .onPreviewKeyEvent { e ->
                                            // Wrap at the ends, as the old popup did: Up on the first line -> last, Down on the last -> first
                                            if (e.type != KeyEventType.KeyDown || firstRow === lastRow) {
                                                false
                                            } else if (row === firstRow && e.key == Key.DirectionUp) {
                                                last.tryRequestFocus()
                                                true
                                            } else if (row === lastRow && e.key == Key.DirectionDown) {
                                                first.tryRequestFocus()
                                                true
                                            } else {
                                                false
                                            }
                                        },
                            )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetRow(
    row: JellytipSheetRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val ink = if (row.destructive) SheetTokens.Danger else SheetTokens.Ink
    val focusedInk = if (row.destructive) SheetTokens.DangerOnFocus else JellytipSurfaceFocus.Ink
    var focused by remember { mutableStateOf(false) }
    val band = Border(BorderStroke(1.dp, SheetTokens.Danger.copy(alpha = 0.38f)), shape = shape)
    val rest = if (row.destructive) SheetTokens.Danger.copy(alpha = 0.14f) else Color.Transparent
    Surface(
        onClick = onClick,
        enabled = row.enabled,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = rest,
                contentColor = ink,
                focusedContainerColor = JellytipSurfaceFocus.Pastel,
                focusedContentColor = focusedInk,
                disabledContainerColor = rest,
                disabledContentColor = SheetTokens.InkSecondary,
            ),
        border = ClickableSurfaceDefaults.border(border = if (row.destructive) band else Border.None, focusedBorder = Border.None),
        modifier =
            modifier
                .onFocusChanged { focused = it.isFocused }
                // the red band stands a little apart from the line above it
                .padding(top = if (row.destructive) 2.dp else 0.dp)
                .fillMaxWidth()
                .heightIn(min = 32.dp)
                .testTag("cinemasheet-row-${row.id}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            val iconInk = LocalContentColor.current.let { if (focused || row.destructive) it else it.copy(alpha = it.alpha * 0.64f) }
            Box(Modifier.size(18.dp).testTag("cinemasheet-icon-${row.id}"), contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalContentColor provides iconInk) {
                    ProvideTextStyle(TextStyle(fontFamily = FontAwesome, fontSize = 12.sp)) {
                        val leading = row.leading
                        if (leading != null) leading() else Text(JellytipCinemaSheetModel.glyph(row.id), maxLines = 1)
                    }
                }
            }
            // The label is measured first and keeps its full width; the hint takes what is left and ellipsizes (a long hint,
            // e.g. a series name, once squeezed "Go to series" down to "...")
            Box(if (row.trailing != null) Modifier.weight(1f) else Modifier) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(fontFamily = JellytipFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium)) {
                    val content = row.content
                    if (content != null) {
                        content()
                    } else {
                        Text(row.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            row.trailing?.invoke()
            row.hint?.takeIf { row.trailing == null }?.let {
                Text(
                    it,
                    color = if (focused && row.enabled) SheetTokens.HintOnFocus else SheetTokens.Muted,
                    fontFamily = JellytipFontFamily,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun CloseButton(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = 0.05f),
                contentColor = SheetTokens.InkSecondary,
                focusedContainerColor = JellytipSurfaceFocus.Pastel,
                focusedContentColor = JellytipSurfaceFocus.Ink,
            ),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, SheetTokens.Hairline), shape = CircleShape),
            ),
        // Not a D-pad stop: the lines wrap at the ends and Back closes the sheet (the ✕ is the visual cue)
        modifier = Modifier.size(24.dp).focusProperties { canFocus = false }.testTag("cinemasheet-close"),
    ) {
        Text("✕", fontSize = 12.sp, modifier = Modifier.align(Alignment.Center))
    }
}
