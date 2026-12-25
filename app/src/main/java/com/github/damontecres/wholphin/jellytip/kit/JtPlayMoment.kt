package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette

/**
 * The Play moment for a surface: `val play = rememberJtPlayMoment()`, then `play.play(iconBounds) { page = Player }` in
 * onClick, and [JtPlayLayer] on top. Keep both above what is swapped, or the swap would take the moment away with it.
 *
 * [plainCut] swaps in one frame with no sheet, as reduced motion does. It is here because what the sheet costs on the
 * Chromecast has NOT been measured: until it has, a screen for that device should be able to choose the cut.
 */
@Composable
fun rememberJtPlayMoment(
    plainCut: Boolean = false,
    reduced: Boolean = rememberReducedMotion(),
): JtPlayMoment {
    val scope = rememberCoroutineScope()
    val cut = plainCut || reduced
    val moment = remember(scope, cut) { JtPlayMoment(scope, cut) }
    DisposableEffect(moment) { onDispose { moment.cancel() } }
    return moment
}

/**
 * Where the moment draws; empty at rest. It fills its parent and takes no input. The sheet is one path in one flat colour:
 * it is recorded once, and only its layer's translation changes per frame.
 */
@Composable
fun JtPlayLayer(
    moment: JtPlayMoment,
    modifier: Modifier = Modifier,
    coat: Color = JellytipPalette.Jelly,
) {
    val markSize = JtMoves.Play.MARK_SIZE.dp
    val markPx = with(LocalDensity.current) { markSize.toPx() }
    SideEffect { moment.markSize = markPx }
    DisposableEffect(moment) { onDispose { moment.surface = Size.Zero } }
    Box(
        modifier.fillMaxSize().clipToBounds().onGloballyPositioned {
            moment.surface = Size(it.size.width.toFloat(), it.size.height.toFloat())
            moment.origin = it.positionInRoot()
        },
    ) {
        val run = moment.run
        if (run != null) {
            val sheet = remember(run.shape) { run.shape.sheet() }
            Canvas(Modifier.fillMaxSize().graphicsLayer { translationY = run.coatY }) { drawPath(sheet, coat) }

            val triangle = remember { parseJtPath(JtDipSpec.Forms.getValue(JtIcons.Play.name).clip) }
            val ink by remember(run) { derivedStateOf { run.markInk } }
            Canvas(
                Modifier.size(markSize).graphicsLayer {
                    val mark = run.mark
                    translationX = mark.centre.x - size.width / 2f
                    translationY = mark.centre.y - size.height / 2f
                    scaleX = mark.scale
                    scaleY = mark.scale
                },
            ) {
                val color = if (ink) JellytipPalette.Night else JellytipPalette.Vanilla
                inIconGrid(JtIcons.Play) {
                    drawPath(triangle, color)
                    drawPath(triangle, color, style = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}
