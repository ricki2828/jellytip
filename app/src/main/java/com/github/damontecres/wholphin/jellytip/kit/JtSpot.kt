package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette

/**
 * An empty-state drawing that arrives once: it fades in, then the coat runs down it (0.8 s from its first composition), and
 * rests as JtIcon draws it. It never plays again while it stays in the composition. [arrive] false, or turned false on the
 * way, shows it at rest; so does reduced motion.
 */
@Composable
fun JtSpot(
    modifier: Modifier = Modifier,
    icon: JtIconData = JtIcons.Spot,
    tint: Color = LocalContentColor.current,
    size: Dp = 120.dp,
    accent: Color = JellytipPalette.Jelly,
    arrive: Boolean = true,
    reduced: Boolean = rememberReducedMotion(),
) {
    val form = JtMoves.Spots[icon.name]
    if (form == null) {
        JtIcon(icon, modifier, tint = tint, size = size, accent = accent)
        return
    }
    val moves = arrive && !reduced
    val clock = remember { Animatable(if (moves) 0f else JtSpotMillis.toFloat()) }
    val art = remember(icon) { JtIconArt(icon) }
    val clip = remember(form) { parseJtPath(form.clip) }
    val slab = remember(form) { parseJtPath(form.slab) }

    LaunchedEffect(moves) {
        val end = JtSpotMillis.toFloat()
        if (!moves) {
            clock.snapTo(end)
        } else if (clock.value < end) {
            clock.animateTo(end, tween(durationMillis = JtSpotMillis, easing = LinearEasing))
        }
    }

    Canvas(
        modifier
            .size(width = size * (icon.width / icon.height), height = size)
            .graphicsLayer { alpha = spotFrame(form, clock.value).alpha },
    ) {
        val y = spotFrame(form, clock.value).y
        val parts = art.scope
        parts.reset()
        if (y != null) parts.find("coat").alpha = 0f
        inIconGrid(icon) {
            if (y != null) {
                withTransform({
                    clipPath(clip)
                    translate(0f, y)
                }) {
                    drawPath(slab, accent)
                }
            }
            drawParts(art, tint, accent, on = false)
        }
    }
}
