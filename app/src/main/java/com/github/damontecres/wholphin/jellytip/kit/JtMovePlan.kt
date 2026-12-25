package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import kotlin.math.sign

/*
 * What each move of an icon's coat plays, with nothing of the screen in it. The numbers come from design/kit/direction.json
 * (JtDipGen.kt, JtMovesGen.kt); web/src/kit/dip.ts makes the same plans. Units are grid units.
 */

/** The outline an icon's coat lives in, the wave's height at rest and dipped, and its shift sideways. */
@Immutable
internal class JtDipForm(
    val clip: String,
    val rest: Float,
    val dip: Float,
    val phase: Float,
) {
    fun still(on: Boolean): Float = if (on) dip else rest
}

/** A spot drawing's coat: [slab], solid above its edge, comes down to [dip] inside [clip]. */
@Immutable
internal class JtSpotForm(
    val clip: String,
    val slab: String,
    val dip: Float,
)

/** How turning on moves. The settled drawing is the same for all three. */
enum class JtTurnOn {
    /** The coat rises, 240 ms. */
    Dip,

    /** "Get it" was pressed: the same, 340 ms, together with [JtBadgeDip]. */
    Get,

    /** Listening: up, then one whole wave goes by, 900 ms, once. */
    Listen,
}

/** The wave stands at height [y], [x] sideways, at time [at] (0 to 1), and got there by [easing]. */
internal class JtDipKey(
    val at: Float,
    val y: Float,
    val x: Float = 0f,
    val easing: Easing = LinearEasing,
)

/**
 * One move of the coat. While it runs the coat is in the accent if [dipped], in ink if not. Under reduced motion there is
 * no wave: [fade] fades the dipped coat in, and [hold] shows it for a moment and takes it away.
 */
internal class JtDipMove(
    val keys: List<JtDipKey>,
    val millis: Int,
    val dipped: Boolean,
    val fade: Boolean = false,
    val hold: Boolean = false,
) {
    /** 0 to 1 over [millis]. Each move has its own, so a new move and its start appear in the same frame. */
    val clock = Animatable(0f)

    val waves: Boolean
        get() = !fade && !hold

    /** The wave's height at [t], 0 to 1 of the time. */
    fun y(t: Float): Float = at(t) { it.y }

    /** How far the wave has gone sideways at [t]. */
    fun x(t: Float): Float = at(t) { it.x }

    private inline fun at(
        t: Float,
        value: (JtDipKey) -> Float,
    ): Float {
        for (i in 1 until keys.size) {
            val a = keys[i - 1]
            val b = keys[i]
            if (t <= b.at) return value(a) + (value(b) - value(a)) * b.easing.transform((t - a.at) / (b.at - a.at))
        }
        return value(keys.last())
    }
}

/** Up or down to just past [end], then back to it. A wave caught part way across ([x]) goes on to the end of its length. */
private fun settle(
    y: Float,
    x: Float,
    over: Float,
    end: Float,
    millis: Int,
    dipped: Boolean,
    length: Float,
): JtDipMove {
    val endX = if (x == 0f) 0f else length
    return JtDipMove(
        keys =
            listOf(
                JtDipKey(0f, y, x),
                JtDipKey(JtDipSpec.SPLIT, over, endX, JtEase.Cinema),
                JtDipKey(1f, end, endX, JtDipSpec.SetEasing),
            ),
        millis = millis,
        dipped = dipped,
    )
}

/**
 * What a change of icon or of on plays, or null when it is instant. [y] and [x] are where the wave is now, moving or not;
 * [length] is one wave. [turnOn] is for a plain off to on; a new icon always arrives the same way.
 */
internal fun planDip(
    form: JtDipForm,
    iconChanged: Boolean,
    on: Boolean,
    offAtOnce: Boolean,
    reduced: Boolean,
    y: Float,
    x: Float = 0f,
    turnOn: JtTurnOn = JtTurnOn.Dip,
    length: Float = JtMoves.WAVE_LENGTH,
): JtDipMove? {
    if (!on && offAtOnce) return null
    val end = form.still(on)
    if (reduced) {
        if (!on || iconChanged) return null
        return JtDipMove(listOf(JtDipKey(0f, end)), JtDuration.REDUCED_OPACITY, dipped = true, fade = true)
    }
    if (on && !iconChanged && turnOn == JtTurnOn.Listen) {
        val listen = JtMoves.Listen
        return JtDipMove(
            keys =
                listOf(
                    JtDipKey(0f, y, x),
                    JtDipKey(listen.At[1], end, maxOf(x, length * listen.Waves[1]), JtEase.Cinema),
                    JtDipKey(listen.At[2], end, maxOf(x, length * listen.Waves[2])),
                    JtDipKey(1f, end, length, listen.LastEasing),
                ),
            millis = listen.MS,
            dipped = true,
        )
    }
    return settle(
        y = if (iconChanged) JtDipSpec.EMPTY else y,
        x = if (iconChanged) 0f else x,
        over = if (on || iconChanged) end - JtDipSpec.OVERSHOOT else end + JtDipSpec.OVERSHOOT,
        end = end,
        millis =
            when {
                iconChanged -> if (on) JtDipSpec.ARRIVE_MS else JtDipSpec.SURGE_MS
                on && turnOn == JtTurnOn.Get -> JtMoves.Get.MS
                else -> JtDipSpec.DIP_MS
            },
        dipped = on,
        length = length,
    )
}

/**
 * Focus has arrived: the coat comes up to where it already belongs, from the bottom, or from a little below its line when
 * the icon is on. [y] is where a wave in flight is, or null; then it goes on from there instead. Null: nothing plays.
 */
internal fun planSurge(
    form: JtDipForm,
    on: Boolean,
    reduced: Boolean,
    y: Float? = null,
    x: Float = 0f,
    length: Float = JtMoves.WAVE_LENGTH,
): JtDipMove? {
    if (reduced) return null
    val end = form.still(on)
    val from = y ?: if (on) form.dip + JtMoves.Surge.FROM_ON else JtDipSpec.EMPTY
    return settle(from, x, end + sign(end - from) * JtDipSpec.OVERSHOOT, end, JtDipSpec.SURGE_MS, dipped = on, length = length)
}

/** Skip 10 seconds: up to the dipped line and back, in the accent. Reduced motion shows the dipped coat for the first half. */
internal fun planTick(
    form: JtDipForm,
    on: Boolean,
    reduced: Boolean,
    y: Float,
    x: Float = 0f,
    length: Float = JtMoves.WAVE_LENGTH,
): JtDipMove {
    val tick = JtMoves.Tick
    if (reduced) return JtDipMove(listOf(JtDipKey(0f, form.dip)), (tick.MS * tick.SPLIT).toInt(), dipped = true, hold = true)
    val endX = if (x == 0f) 0f else length
    return JtDipMove(
        keys =
            listOf(
                JtDipKey(0f, y, x),
                JtDipKey(tick.SPLIT, form.dip, endX, JtEase.Cinema),
                JtDipKey(1f, form.still(on), endX, JtDipSpec.SetEasing),
            ),
        millis = tick.MS,
        dipped = true,
    )
}

/** [values] at the times [at], reached by [easing] (its index is that of the value being reached). [from] replaces the first. */
internal inline fun keyed(
    at: FloatArray,
    values: FloatArray,
    t: Float,
    from: Float = values[0],
    easing: (Int) -> Easing = { LinearEasing },
): Float {
    for (i in 1 until at.size) {
        if (t <= at[i]) {
            val a = if (i == 1) from else values[i - 1]
            return a + (values[i] - a) * easing(i).transform((t - at[i - 1]) / (at[i] - at[i - 1]))
        }
    }
    return values.last()
}

/** How far down the "Get it" badge is at [t], 0 to 1 of the time, having begun at [from]. */
internal fun badgeY(
    from: Float,
    t: Float,
): Float = keyed(JtMoves.Get.At, JtMoves.Get.Y, t, from) { i -> if (i == 1) JtEase.Cinema else JtDipSpec.SetEasing }

/**
 * The size of a focused row's fill at [t]. The easing is over the whole time and not between the sizes, as in the drawing
 * the owner picked: it is at its largest after about 30 ms and spends the rest settling.
 */
internal fun fillScale(t: Float): Offset {
    val p = JtEase.Cinema.transform(t)
    return Offset(keyed(JtMoves.Fill.At, JtMoves.Fill.X, p), keyed(JtMoves.Fill.At, JtMoves.Fill.Y, p))
}

/** A spot drawing [ms] after it appears: how solid it is, and how far down its slab has come (null: use the drawing's coat). */
internal class JtSpotFrame(
    val alpha: Float,
    val y: Float?,
)

internal val JtSpotMillis: Int = JtMoves.Spot.DELAY_MS + JtMoves.Spot.MS

internal fun spotFrame(
    form: JtSpotForm,
    ms: Float,
): JtSpotFrame {
    val s = JtMoves.Spot
    if (ms >= JtSpotMillis) return JtSpotFrame(1f, null)
    val t = ((ms - s.DELAY_MS) / s.MS).coerceAtLeast(0f)
    val over = form.dip + s.OVERSHOOT
    val y =
        if (t < s.SPLIT) {
            over * s.FallEasing.transform(t / s.SPLIT)
        } else {
            over - s.OVERSHOOT * JtDipSpec.SetEasing.transform((t - s.SPLIT) / (1f - s.SPLIT))
        }
    // The fade eases as every opacity change of the prototype did
    return JtSpotFrame(JtEase.Cinema.transform(((ms - s.FADE_DELAY_MS) / s.FADE_MS).coerceIn(0f, 1f)), y)
}
