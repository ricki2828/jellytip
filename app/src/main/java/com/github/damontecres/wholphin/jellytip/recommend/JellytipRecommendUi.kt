package com.github.damontecres.wholphin.jellytip.recommend

import androidx.compose.foundation.text.KeyboardOptions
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
import com.github.damontecres.wholphin.jellytip.JellytipButton
import com.github.damontecres.wholphin.jellytip.JellytipDialog
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendRules as R
import com.github.damontecres.wholphin.ui.components.DialogItem
import com.github.damontecres.wholphin.ui.preferences.StringInput
import com.github.damontecres.wholphin.ui.preferences.StringInputDialog
import kotlinx.coroutines.launch

/**
 * "Recommend to…" on a details page. [button] is null (and nothing is drawn) for kids, while the rules are unknown, when the
 * server says no (403 / 404: no error text), when there is no friend to send to, or when the title has no TMDB id. [Dialog]
 * draws the picker (and the note input); call it once in the page.
 */
class JellytipRecommendHandle(
    val button: JellytipButton?,
    private val content: @Composable () -> Unit,
) {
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
    val button = if (visible) JellytipButton(R.BUTTON, { open = true }) else null
    return JellytipRecommendHandle(button) {
        // The person may have changed (or become a kid) while the picker was open: it draws nothing then
        if (open && visible && tmdbId != null && svc != null) {
            val list = (friends as? R.Friends.Ok)?.friends.orEmpty()
            val noteNow = note
            val items =
                buildList {
                    failure?.let { add(DialogItem(headlineContent = { Text(it) }, onClick = {})) }
                    add(
                        DialogItem(
                            headlineContent = { Text(R.NOTE_HINT) },
                            supportingContent = if (noteNow != null) ({ Text(noteNow, maxLines = 2) }) else null,
                            onClick = { noteOpen = true },
                        ),
                    )
                    for (f in list) {
                        add(
                            DialogItem(headlineContent = { Text(f.name) }, enabled = !sending, onClick = {
                                scope.launch {
                                    sending = true
                                    failure = null
                                    val res = svc.send(f, media, tmdbId, title, year, note)
                                    sending = false
                                    when (res) {
                                        null -> Unit // the same send is already under way, or the person changed
                                        is R.SendResult.Sent -> {
                                            open = false
                                            note = null
                                            runCatching { com.github.damontecres.wholphin.ui.showToast(context, R.sentText(f.name)) }
                                        }
                                        R.SendResult.Hidden -> open = false
                                        is R.SendResult.Refused -> failure = res.text
                                        R.SendResult.MayNotHaveSent -> failure = R.FAILED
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
