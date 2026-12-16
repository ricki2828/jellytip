package com.github.damontecres.wholphin.jellytip

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.MaterialTheme

/**
 * System 2030 Optical Focus for every Jellytip card: 1.045x scale, crisp 1.5 dp Warm Ivory rim,
 * subtle obsidian depth (no thick white glow), and GPU-composited sibling dimming to 68%.
 */
object JellytipFocus {
    val Cream = Color(0xFFF2F0EC)
    const val SCALE = 1.045f
    const val DIM_ALPHA = 0.68f

    /** Wide cards share the unified 1.045x optical lift so tiles never crowd their gap. */
    const val WIDE_SCALE = 1.045f
    val WIDE_CARD_WIDTH = 150.dp

    @Composable
    fun scale() = CardDefaults.scale(focusedScale = SCALE)

    @Composable
    fun scaleFor(width: androidx.compose.ui.unit.Dp) = CardDefaults.scale(focusedScale = if (width >= WIDE_CARD_WIDTH) WIDE_SCALE else SCALE)

    @Composable
    fun border(shape: Shape = MaterialTheme.shapes.medium) =
        CardDefaults.border(focusedBorder = Border(BorderStroke(1.5.dp, Cream.copy(alpha = 0.92f)), shape = shape))

    @Composable
    fun glow() = CardDefaults.glow(focusedGlow = Glow(Color.Black.copy(alpha = 0.55f), 14.dp))
}

/** True while focus is inside the enclosing card row (provided by [Modifier.trackRowFocus] users). */
val LocalJellytipRowFocused = compositionLocalOf { false }

/** Dims a card to 68% when its row has focus but the card itself does not — deferred to graphicsLayer (zero 60fps recomposition). */
@Composable
fun Modifier.jellytipSiblingDim(focused: Boolean): Modifier {
    val rowFocused = LocalJellytipRowFocused.current
    val a = animateFloatAsState(if (rowFocused && !focused) JellytipFocus.DIM_ALPHA else 1f, tween(160), label = "jellytip-dim")
    return graphicsLayer { alpha = a.value }
}

/** Wraps a row: [content] receives a modifier that tracks row focus, and its cards see [LocalJellytipRowFocused]. */
@Composable
fun JellytipRowFocusScope(content: @Composable (Modifier) -> Unit) {
    var rowFocused by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalJellytipRowFocused provides rowFocused) {
        content(Modifier.onFocusChanged { rowFocused = it.hasFocus })
    }
}

/**
 * Returning from a trailer/external activity resumes the same composition, so no one re-requests focus and it
 * falls to the nav drawer (which then opens). On resume, if nothing on this page holds focus, put it back on [header].
 */
@Composable
fun RestoreFocusOnResume(
    header: androidx.compose.ui.focus.FocusRequester,
    pageHasFocus: Boolean,
) {
    val hasFocus by androidx.compose.runtime.rememberUpdatedState(pageHasFocus)
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        if (!hasFocus) {
            try {
                header.requestFocus()
            } catch (_: IllegalStateException) {
            }
        }
        onPauseOrDispose { }
    }
}

/**
 * A details page's first focus is [target] (the hero's Play row) until the person presses a key. A request made once at
 * open is not enough: when the page opens from a sheet / menu (its own window), the app window gets focus back as that
 * closes, and if nothing here holds focus at that moment Android enters the first focusable node, the synopsis line above
 * the buttons. So for [windowMs] after open, while no key has been pressed ([keyTouches] is the page's key count) and
 * [enabled] (no section landing in flight), focus that is not on the target is put back on it.
 */
@Composable
fun HoldOpeningFocus(
    target: androidx.compose.ui.focus.FocusRequester,
    onTarget: () -> Boolean,
    keyTouches: IntArray,
    enabled: () -> Boolean = { true },
    windowMs: Long = 2500L,
) {
    val isOn by androidx.compose.runtime.rememberUpdatedState(onTarget)
    val isEnabled by androidx.compose.runtime.rememberUpdatedState(enabled)
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val base = keyTouches[0]
        var waited = 0L
        while (waited <= windowMs && keyTouches[0] == base) {
            if (isEnabled() && !isOn()) {
                try {
                    target.requestFocus()
                } catch (_: IllegalStateException) {
                }
            }
            kotlinx.coroutines.delay(50L)
            waited += 50L
        }
    }
}
