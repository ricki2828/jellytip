package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The press: the pressed thing, and only it, dips in size once. Call [play] from onClick and put [jtPress] on the thing. */
@Stable
class JtPress internal constructor(
    private val scope: CoroutineScope,
    private val reduced: Boolean,
) {
    private class Run(
        val from: Float,
    ) {
        val clock = Animatable(0f)
    }

    private var run by mutableStateOf<Run?>(null)
    private var job: Job? = null

    /** Read while drawing. */
    val scale: Float
        get() = run?.let { pressScale(it.from, it.clock.value) } ?: 1f

    /** A second press starts from the size the first one has reached. Nothing plays under reduced motion. */
    fun play() {
        if (reduced) return
        val next = Run(scale)
        job?.cancel()
        run = next
        job = scope.launch { next.clock.animateTo(1f, tween(durationMillis = JtDipSpec.PRESS_MS, easing = LinearEasing)) }
    }
}

/** The size at [t], 0 to 1 of the time, for a press that began at size [from]. */
internal fun pressScale(
    from: Float,
    t: Float,
): Float {
    val at = JtDipSpec.PressAt
    val sizes = JtDipSpec.PressScale
    for (i in 1 until at.size) {
        if (t <= at[i]) {
            val a = if (i == 1) from else sizes[i - 1]
            return a + (sizes[i] - a) * ((t - at[i - 1]) / (at[i] - at[i - 1]))
        }
    }
    return 1f
}

@Composable
fun rememberJtPress(): JtPress {
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    return remember(scope, reduced) { JtPress(scope, reduced) }
}

fun Modifier.jtPress(press: JtPress): Modifier =
    graphicsLayer {
        val s = press.scale
        scaleX = s
        scaleY = s
    }
