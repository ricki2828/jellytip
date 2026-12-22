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
): Float = keyed(JtDipSpec.PressAt, JtDipSpec.PressScale, t, from)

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

/**
 * "Get it" was pressed: its badge goes down once and comes back, while the icon's coat rises (JtTurnOn.Get, the same time).
 * Call [play] from onClick and put [jtBadgeDip] on the badge. A second press starts from where the badge is.
 */
@Stable
class JtBadgeDip internal constructor(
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

    /** In dp, downwards. Read while drawing. */
    val offset: Float
        get() = run?.let { badgeY(it.from, it.clock.value) } ?: 0f

    /** Nothing plays under reduced motion. */
    fun play() {
        if (reduced) return
        val next = Run(offset)
        job?.cancel()
        run = next
        job = scope.launch { next.clock.animateTo(1f, tween(durationMillis = JtMoves.Get.MS, easing = LinearEasing)) }
    }
}

@Composable
fun rememberJtBadgeDip(reduced: Boolean = rememberReducedMotion()): JtBadgeDip {
    val scope = rememberCoroutineScope()
    return remember(scope, reduced) { JtBadgeDip(scope, reduced) }
}

fun Modifier.jtBadgeDip(badge: JtBadgeDip): Modifier = graphicsLayer { translationY = badge.offset * density }
