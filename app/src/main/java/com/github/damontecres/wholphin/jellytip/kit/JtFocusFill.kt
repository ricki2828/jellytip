package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.scale
import com.github.damontecres.wholphin.jellytip.JellytipFocus

private class JtFillState(
    focused: Boolean,
) {
    /** The arrival of this focus has been started (or needed no start: it was there from the first composition). */
    var started by mutableStateOf(focused)
    val clock = Animatable(1f)
}

/**
 * The cream behind a focused row. It is there, whole, on the first frame of focus, a little small; it settles over 180 ms.
 * Only the fill changes size: what is drawn on it stays still. When focus goes the fill goes in one frame. It reaches just
 * outside the row on the way (3% in height), so do not clip the row.
 */
@Composable
fun Modifier.jtFocusFill(
    focused: Boolean,
    shape: Shape = RoundedCornerShape(JtRadius.Md),
    color: Color = JellytipFocus.Cream,
    reduced: Boolean = rememberReducedMotion(),
): Modifier {
    val state = remember { JtFillState(focused) }
    LaunchedEffect(focused) {
        if (!focused) {
            state.started = false
        } else if (!state.started) {
            state.clock.snapTo(if (reduced) 1f else 0f)
            state.started = true
            if (!reduced) state.clock.animateTo(1f, tween(durationMillis = JtMoves.Fill.MS, easing = LinearEasing))
        }
    }
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind {
            if (focused) {
                val s = if (reduced) Offset(1f, 1f) else fillScale(if (state.started) state.clock.value else 0f)
                scale(s.x, s.y) { drawOutline(outline, color) }
            }
        }
    }
}
