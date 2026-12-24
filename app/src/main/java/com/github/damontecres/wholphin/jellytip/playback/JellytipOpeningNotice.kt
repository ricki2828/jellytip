package com.github.damontecres.wholphin.jellytip.playback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop

/** [title] was asked for and is on its way; what was on screen still is. Nothing for an answer within [afterMs]. */
@Composable
fun JellytipOpeningNotice(
    title: String?,
    modifier: Modifier = Modifier,
    afterMs: Long = SHOW_AFTER_MS,
) {
    var late by remember(title) { mutableStateOf(false) }
    LaunchedEffect(title) {
        if (title != null) {
            delay(afterMs)
            late = true
        }
    }
    if (title == null || !late) return
    Text(
        text = "Opening $title…",
        color = Color.White,
        fontSize = 18.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .padding(horizontal = 48.dp, vertical = 32.dp)
                .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(24.dp))
                .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}

private const val SHOW_AFTER_MS = 200L

/**
 * Over every page: "Opening …" while a title's saved place is asked for, and the end of that wait when the person does something
 * else. [top] = the page on screen. A menu, sheet or trailer is a window of its own, so this one loses the focus (as when the app
 * is left); a page left and opened again is seen here too.
 */
@Composable
internal fun JellytipStartWait(
    top: () -> Any?,
    modifier: Modifier = Modifier,
) {
    val title by IptvFilmStart.opening.collectAsState()
    val window = LocalWindowInfo.current
    val page by rememberUpdatedState(top)
    LaunchedEffect(window) {
        snapshotFlow { window.isWindowFocused }.drop(1).collect { focused -> if (!focused) IptvFilmStart.moved() }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { page() }.drop(1).collect { IptvFilmStart.pageChanged(it) }
    }
    JellytipOpeningNotice(title, modifier, afterMs = 500L)
}
