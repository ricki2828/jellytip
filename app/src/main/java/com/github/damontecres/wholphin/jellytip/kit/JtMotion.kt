package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.github.damontecres.wholphin.jellytip.JellytipSession

/** True when the viewer has turned system animations off (animator duration scale 0). Read once per screen. */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { JellytipSession.reducedMotion(context) }
}

/**
 * The kit's one timing rule: a tween normally; with [reduced] motion, nothing moves (a snap) and an [opacity] change
 * takes [JtDuration.REDUCED_OPACITY]. While the system scale is 0 Compose also ends its own animations at once, so on a
 * real TV that fade lands instantly unless the caller supplies its own MotionDurationScale. Both end the same.
 */
fun <T> jtTweenSpec(
    durationMillis: Int,
    easing: Easing,
    reduced: Boolean,
    opacity: Boolean = false,
): FiniteAnimationSpec<T> =
    when {
        !reduced -> tween<T>(durationMillis = durationMillis, easing = easing)
        opacity -> tween<T>(durationMillis = JtDuration.REDUCED_OPACITY, easing = LinearEasing)
        else -> snap<T>()
    }

/** [jtTweenSpec] with the viewer's setting: `animateFloatAsState(x, jtTween(JtDuration.FOCUS))`. */
@Composable
fun <T> jtTween(
    durationMillis: Int,
    easing: Easing = JtEase.Cinema,
    opacity: Boolean = false,
): FiniteAnimationSpec<T> = jtTweenSpec(durationMillis, easing, rememberReducedMotion(), opacity)
