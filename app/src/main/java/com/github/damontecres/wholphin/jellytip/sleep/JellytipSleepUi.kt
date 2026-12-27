package com.github.damontecres.wholphin.jellytip.sleep

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipDialog
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.ui.components.DialogItem
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import kotlinx.coroutines.delay

/** OK on the T-60 notice keeps watching. The notice has no focus, so the player's own key handler gets a first look here. */
object JellytipSleepKeys {
    private var swallowUp = false

    @Volatile
    private var paused = false

    /** While the host is paused (e.g. auto-match calm panel), OK belongs to the panel rather than extending a hidden notice. */
    fun setPaused(value: Boolean) {
        paused = value
        if (value) swallowUp = false
    }

    /** True when [e] was the OK that extends the timer (its key-up is swallowed too, so it does not also pause). */
    fun consume(e: KeyEvent): Boolean {
        if (paused) return false
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        if (!ok) return false
        if (e.type == KeyEventType.KeyUp) {
            val was = swallowUp
            swallowUp = false
            return was
        }
        if (e.type == KeyEventType.KeyDown) {
            // A held OK repeats KeyDown: all of them are ours until the KeyUp
            if (swallowUp) return true
            if (noticeUp()) {
                swallowUp = true
                JellytipSleepTimer.extendNow()
                return true
            }
        }
        return false
    }

    /** A new player page: a swallow left from another page's OK must not eat this page's first key. */
    fun reset() {
        swallowUp = false
        paused = false
    }

    fun noticeUp(now: Long = System.currentTimeMillis()): Boolean =
        !paused && JellytipSleepTimer.tick(JellytipSleepTimer.state.value.mode, now) is JellytipSleepTimer.Tick.Notice
}

/**
 * Mounted once by each player page: keeps the timer attached while the page is up (leaving the player cancels it after a
 * short grace, so an episode hand-over keeps it), looks once a second, draws the quiet T-60 notice (no focus, no key of its
 * own) and calls [onStop] at expiry. [onStop] must be the player's existing stop / exit path; the host never plays anything.
 */
@Composable
fun JellytipSleepHost(
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    nowMs: () -> Long = { System.currentTimeMillis() },
) {
    val stop by rememberUpdatedState(onStop)
    val isPaused by rememberUpdatedState(paused)
    val clock by rememberUpdatedState(nowMs)
    val s by JellytipSleepTimer.state.collectAsState()
    var now by remember { mutableLongStateOf(clock()) }
    DisposableEffect(Unit) {
        JellytipSleepTimer.attach(clock())
        JellytipSleepKeys.reset()
        onDispose {
            JellytipSleepKeys.setPaused(false)
            JellytipSleepTimer.detach()
        }
    }
    DisposableEffect(paused) {
        if (paused) {
            JellytipSleepKeys.setPaused(true)
            val startedAt = clock()
            onDispose {
                val elapsed = (clock() - startedAt).coerceAtLeast(0L)
                JellytipSleepTimer.shiftBy(elapsed)
                now = clock()
                JellytipSleepKeys.setPaused(false)
            }
        } else {
            JellytipSleepKeys.setPaused(false)
            onDispose { }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            if (isPaused) continue
            now = clock()
            val m = JellytipSleepTimer.state.value.mode
            if (JellytipSleepTimer.tick(m, now) is JellytipSleepTimer.Tick.Stop) {
                JellytipSleepTimer.off()
                JellytipSleepTimer.stoppedBySleep()
                stop()
            }
        }
    }
    val tick = if (paused) null else JellytipSleepTimer.tick(s.mode, now)
    Box(modifier.fillMaxSize()) {
        (tick as? JellytipSleepTimer.Tick.Notice)?.let { n ->
            Text(
                JellytipSleepTimer.noticeText(n.secs),
                color = JellytipPalette.Vanilla,
                fontFamily = JellytipFontFamily,
                fontSize = 16.sp,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 96.dp)
                        .background(Color(0xCC0A0A0A), RoundedCornerShape(10.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/** What to call "this" in the menu and which choices exist. */
@Composable
fun JellytipSleepDialog(
    live: Boolean,
    film: Boolean,
    onDismissRequest: () -> Unit,
) {
    val rules by JellytipKids.rulesFlow.collectAsState()
    // Unknown counts as kids: the restricted list until the profile is known; Off is always offered
    val kids = rules != KidsRules.Adult
    val s by JellytipSleepTimer.state.collectAsState()
    JellytipDialog(
        showDialog = true,
        title = "Sleep timer: " + JellytipSleepTimer.status(s.mode, System.currentTimeMillis(), film),
        dialogItems =
            JellytipSleepTimer.choices(kids, live, film).map { c ->
                DialogItem(c.label, dismissOnClick = true) { JellytipSleepTimer.set(c) }
            },
        onDismissRequest = onDismissRequest,
    )
}

/** The menu line's value: the armed timer, or Off. */
fun sleepMenuValue(film: Boolean): String = JellytipSleepTimer.status(JellytipSleepTimer.state.value.mode, System.currentTimeMillis(), film)
