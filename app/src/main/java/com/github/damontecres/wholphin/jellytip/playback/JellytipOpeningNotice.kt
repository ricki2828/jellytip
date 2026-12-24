package com.github.damontecres.wholphin.jellytip.playback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** Next / Previous was pressed and [title] is on its way; the current one is still on screen. Nothing for a quick answer. */
@Composable
fun JellytipOpeningNotice(
    title: String?,
    modifier: Modifier = Modifier,
) {
    var late by remember(title) { mutableStateOf(false) }
    LaunchedEffect(title) {
        if (title != null) {
            delay(SHOW_AFTER_MS)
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
