package com.github.damontecres.wholphin.jellytip.recommend

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipDialog
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendRules as R
import com.github.damontecres.wholphin.ui.components.DialogItem
import com.github.damontecres.wholphin.ui.preferences.StringInput
import com.github.damontecres.wholphin.ui.preferences.StringInputDialog
import kotlinx.coroutines.launch

/**
 * "Recommend to…" on a details page, as a line of its More menu ([JellytipRecommendHandle.menuItem]). It is null (and nothing is drawn) for kids, while the rules are unknown, when the
 * server says no (403 / 404: no error text), when there is no friend to send to, or when the title has no TMDB id. [Dialog]
 * draws the picker (and the note input); call it once in the page.
 */
class JellytipRecommendHandle(
    /** Opens the picker; null when the feature is not available here (kids, no friends, no TMDB id, server says no). */
    val openPicker: (() -> Unit)?,
    private val content: @Composable () -> Unit,
) {
    /** The "Recommend to…" line of the More menu (every details page keeps its hero buttons as they were); null when unavailable. */
    val menuItem: DialogItem? =
        openPicker?.let { open -> DialogItem(headlineContent = { Text(R.BUTTON) }, onClick = open, dismissOnClick = true) }

    @Composable
    fun Dialog() = content()
}

@Composable
fun rememberJellytipRecommend(
    /** movie | series */
    media: String,
    tmdbId: Int?,
    title: String,
    year: Int?,
): JellytipRecommendHandle {
    val svc = JellytipRecommendService.shared
    val rules by JellytipKids.rulesFlow.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val usable = svc != null && tmdbId != null && R.mayUse(rules) && user.isNotEmpty()
    LaunchedEffect(usable, user) { if (usable) svc?.loadFriends() }
    val friendsFlow = remember(svc) { svc?.friendsFlow ?: kotlinx.coroutines.flow.MutableStateFlow<JellytipRecommendService.Scoped<R.Friends>?>(null) }
    val friendsState by friendsFlow.collectAsState()
    val friends = if (svc != null) friendsState?.takeIf { it.user == user }?.value else null
    var open by remember(tmdbId) { mutableStateOf(false) }
    var noteOpen by remember(tmdbId) { mutableStateOf(false) }
    var note by remember(tmdbId) { mutableStateOf<String?>(null) }
    var failure by remember(tmdbId) { mutableStateOf<String?>(null) }
    var sending by remember(tmdbId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val visible = usable && R.buttonVisible(rules, friends)
    return JellytipRecommendHandle(if (visible) ({ open = true }) else null) {
        // The person may have changed (or become a kid) while the picker was open: it draws nothing then
        if (open && visible && tmdbId != null && svc != null) {
            val list = (friends as? R.Friends.Ok)?.friends.orEmpty()
            val noteNow = note
            val noteSupport: @Composable (() -> Unit)? = if (noteNow != null) ({ Text(noteNow, maxLines = 2) }) else null
            val items =
                buildList {
                    failure?.let { add(DialogItem(headlineContent = { Text(it) }, onClick = {})) }
                    add(
                        DialogItem(
                            headlineContent = { Text(R.NOTE_HINT) },
                            supportingContent = noteSupport,
                            onClick = { noteOpen = true },
                        ),
                    )
                    for (f in list) {
                        add(
                            DialogItem(headlineContent = { Text(f.name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, enabled = !sending, onClick = {
                                // A second press while one is in flight does nothing (and cannot flip `sending` back to false)
                                if (!sending) {
                                  sending = true
                                  scope.launch {
                                    failure = null
                                    try {
                                        val res = svc.send(f, media, tmdbId, title, year, note)
                                        when (res) {
                                            null -> Unit // the person changed
                                            is R.SendResult.Sent -> {
                                                open = false
                                                note = null
                                                // `existing`: an earlier send stands (with its own note), whatever was typed since
                                                runCatching { com.github.damontecres.wholphin.ui.showToast(context, if (res.existing) R.alreadySentText(f.name) else R.sentText(f.name)) }
                                            }
                                            R.SendResult.Hidden -> open = false
                                            is R.SendResult.Refused -> failure = res.text
                                            R.SendResult.MayNotHaveSent -> failure = R.FAILED
                                        }
                                    } finally {
                                        sending = false
                                    }
                                  }
                                }
                            }),
                        )
                    }
                }
            if (!noteOpen) {
                JellytipDialog(
                    showDialog = true,
                    title = R.PICKER_TITLE,
                    dialogItems = items,
                    onDismissRequest = {
                        open = false
                        failure = null
                    },
                    dismissOnClick = false,
                    waitToLoad = false,
                )
            } else {
                StringInputDialog(
                    input =
                        StringInput(
                            title = R.NOTE_HINT,
                            value = note,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                            onSubmit = {},
                        ),
                    onSave = {
                        note = R.note(it)
                        noteOpen = false
                    },
                    onDismissRequest = { noteOpen = false },
                )
            }
        }
    }
}

/** The row surface colours (ClickableSurfaceDefaults.colors is composable: called from a composable function, not a local fun). */
@Composable
private fun recRowColors(read: Boolean) =
    ClickableSurfaceDefaults.colors(
        containerColor = Color.White.copy(alpha = if (read) 0.04f else 0.09f),
        focusedContainerColor = JellytipSurfaceFocus.Pastel,
        contentColor = JellytipPalette.Vanilla,
        focusedContentColor = JellytipSurfaceFocus.Ink,
        pressedContainerColor = JellytipSurfaceFocus.Pastel,
        pressedContentColor = JellytipSurfaceFocus.Ink,
    )

/**
 * One friend's recommendation in the Inbox: "From <name>", the title and year, their note, and whether it is available for
 * the person. OK opens it; Right reaches Dismiss. Title and note are the sender's text: drawn as plain text, never parsed.
 */
@Composable
fun JellytipRecommendRow(
    rec: R.Rec,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    val unreadColors = recRowColors(read = false)
    val readColors = recRowColors(read = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().focusGroup()) {
        Surface(
            onClick = onOpen,
            shape = ClickableSurfaceDefaults.shape(shape),
            border = JellytipSurfaceFocus.border(shape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
            colors = if (rec.read) readColors else unreadColors,
            modifier = modifier.weight(1f),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text((if (!rec.read) "\u25CF " else "") + R.fromLine(rec.from.name), fontFamily = JellytipFontFamily, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(R.titleLine(rec.title, rec.year), fontFamily = JellytipFontFamily, fontSize = 16.sp, maxLines = 2)
                rec.note?.let { Text(it, fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 3) }
                R.availabilityText(rec.available)?.let { Text(it, fontFamily = JellytipFontFamily, fontSize = 12.sp) }
            }
        }
        Surface(
            onClick = onDismiss,
            shape = ClickableSurfaceDefaults.shape(shape),
            border = JellytipSurfaceFocus.border(shape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
            colors = readColors,
        ) {
            Text(R.DISMISS, fontFamily = JellytipFontFamily, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
}

/**
 * One recommendation the person sent: "To <name>", the title and year, their note. "Take back" is the one focus stop (the info is
 * plain text); while it is in flight the button reads "\u2026" and a second press does nothing. Title and note are drawn as plain text.
 */
@Composable
fun JellytipSentRow(
    sent: R.Sent,
    busy: Boolean,
    onTakeBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    val colors = recRowColors(read = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(R.toLine(sent.to.name), color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(R.titleLine(sent.title, sent.year), color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontSize = 16.sp, maxLines = 2)
            sent.note?.let { Text(it, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 3) }
        }
        Surface(
            onClick = { if (!busy) onTakeBack() },
            shape = ClickableSurfaceDefaults.shape(shape),
            border = JellytipSurfaceFocus.border(shape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
            colors = colors,
            modifier = modifier,
        ) {
            Text(if (busy) "\u2026" else R.TAKE_BACK, fontFamily = JellytipFontFamily, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
}
