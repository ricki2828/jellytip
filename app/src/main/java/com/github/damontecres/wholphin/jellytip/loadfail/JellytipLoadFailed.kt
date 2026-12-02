package com.github.damontecres.wholphin.jellytip.loadfail

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay

/**
 * The one TV "couldn't load" screen: a plain heading and sentence (never an exception dump), Try again focused by default,
 * Back, and a quiet "Trying again in N s..." line while an automatic retry is scheduled (the shared 5 s doubling to 5 min
 * backoff). Only a 404 is "not found": no Try again and no retry. Back also works from the remote's Back key (the page's own).
 *
 * @param what what failed, in words ("this title", "the guide")
 * @param error the failure, used only to tell a 404 from the rest
 * @param retryKey identifies the screen so a retry that fails again waits longer
 * @param onRetry reload; called by the button and by the automatic retry
 */
@Composable
fun JellytipLoadFailed(
    what: String?,
    error: Throwable?,
    retryKey: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    status: Int? = JellytipLoadFail.statusOf(error),
    autoRetry: Boolean = true,
    onBack: (() -> Unit)? = null,
) {
    val kind = JellytipLoadFail.kindOf(status)
    val retry by rememberUpdatedState(onRetry)
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val back: () -> Unit = onBack ?: { dispatcher?.onBackPressed() }
    var secondsLeft by remember(retryKey) { mutableIntStateOf(JellytipLoadFail.retryInSeconds(JellytipLoadFail.shared.next(retryKey))) }
    val gate = remember(retryKey) { JellytipLoadFail.Gate() }
    // One request at a time: the button and the timer share the gate, and either one restarts the countdown
    val retryNow: () -> Unit = {
        if (gate.allow()) {
            retry()
            secondsLeft = JellytipLoadFail.retryInSeconds(JellytipLoadFail.shared.next(retryKey))
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (kind == JellytipLoadFail.Kind.Retryable && autoRetry) {
        // Keeps going while this screen stays up (a retry that fails again leaves the error in place): each round waits
        // longer. Only while the app is in front: the countdown pauses in the background and resumes with the screen.
        LaunchedEffect(retryKey, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    while (secondsLeft > 0) {
                        delay(1_000L)
                        secondsLeft--
                    }
                    retryNow()
                    delay(1_000L) // never spin if the gate turned this round down
                }
            }
        }
    }
    val primary = remember { FocusRequester() }
    LaunchedEffect(kind) {
        androidx.compose.runtime.withFrameNanos { }
        primary.tryRequestFocus()
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        modifier = modifier.fillMaxSize().padding(48.dp),
    ) {
        Text(
            JellytipLoadFail.heading(kind, what),
            color = JellytipPalette.Vanilla,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 34.sp,
            textAlign = TextAlign.Center,
        )
        Text(
            JellytipLoadFail.message(kind, status),
            color = JellytipPalette.Vanilla.copy(alpha = 0.75f),
            fontFamily = JellytipFontFamily,
            fontSize = 20.sp,
            textAlign = TextAlign.Center,
        )
        if (autoRetry) {
            JellytipLoadFail.retryLine(kind, secondsLeft)?.let {
                Text(
                    it,
                    color = JellytipPalette.Vanilla.copy(alpha = 0.55f),
                    fontFamily = JellytipFontFamily,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 10.dp)) {
            if (kind == JellytipLoadFail.Kind.Retryable) {
                FailButton("Try again", onClick = retryNow, modifier = Modifier.focusRequester(primary))
                FailButton("Back", onClick = back)
            } else {
                FailButton("Back", onClick = back, modifier = Modifier.focusRequester(primary))
            }
        }
    }
}

@Composable
private fun FailButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(shape),
        border = JellytipSurfaceFocus.border(shape),
        scale = JellytipSurfaceFocus.scale(),
        colors = JellytipSurfaceFocus.colors(),
        modifier = modifier,
    ) {
        Text(label, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, modifier = Modifier.padding(horizontal = 26.dp, vertical = 12.dp))
    }
}
