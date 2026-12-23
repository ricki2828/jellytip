package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette

/** At this height and below an icon uses its small drawing: fewer details, heavier line. */
val JtSmallMax: Dp = 18.dp

/** When a part is painted in the accent instead of the content colour. */
enum class JtAccent { Never, WhenOn, Always }

/** One element of a drawing. [part] is what motion addresses; several elements may share it. Lengths are in grid units. */
@Immutable
class JtIconPart(
    val part: String,
    val path: String,
    val stroke: Boolean,
    val strokeWidth: Float = 0f,
    val cap: StrokeCap = StrokeCap.Butt,
    val join: StrokeJoin = StrokeJoin.Miter,
    val alpha: Float = 1f,
    val evenOdd: Boolean = false,
    /** [alpha] while the icon is on. */
    val onAlpha: Float = alpha,
    val accent: JtAccent = JtAccent.Never,
)

/** A generated drawing: see JtIconsGen.kt. Icons are 24 x 24 units; a spot drawing has a box of its own. */
@Immutable
class JtIconData(
    val name: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val parts: List<JtIconPart>,
    val small: JtIconData? = null,
) {
    val partNames: List<String> = parts.map { it.part }.distinct()

    /** The drawing to use at height [size]. */
    fun at(size: Dp): JtIconData = if (small != null && size <= JtSmallMax) small else this
}

/** How a part differs from its drawing in this frame. Lengths are in grid units, so one value works at every size. */
class JtPartOverride internal constructor(
    private val centreX: Float,
    private val centreY: Float,
) {
    /** Replaces the part's own alpha (a part drawn at 0 can be shown). Unset (NaN) keeps it. */
    var alpha: Float = Float.NaN
    var translateX: Float = 0f
    var translateY: Float = 0f
    var scaleX: Float = 1f
    var scaleY: Float = 1f

    /** The point [scaleX] and [scaleY] grow from; the middle of the drawing unless set. */
    var pivotX: Float = centreX
    var pivotY: Float = centreY

    /** How much of a stroked part is drawn, 0 to 1 from its start. In a part with several contours all start together. */
    var trim: Float = 1f

    /** Replaces the part's colour; unset keeps the icon's tint, or the accent where the drawing says so. */
    var tint: Color = Color.Unspecified

    internal val moved: Boolean
        get() = translateX != 0f || translateY != 0f || scaleX != 1f || scaleY != 1f

    internal fun reset() {
        alpha = Float.NaN
        translateX = 0f
        translateY = 0f
        scaleX = 1f
        scaleY = 1f
        pivotX = centreX
        pivotY = centreY
        trim = 1f
        tint = Color.Unspecified
    }
}

/** Receiver of JtIcon's `parts`. It runs while drawing, so reading an animated value here redraws without recomposing. */
class JtPartScope internal constructor(
    private val icon: JtIconData,
) {
    private val overrides = Array(icon.partNames.size) { newOverride() }
    private val unknown = newOverride()

    private fun newOverride() = JtPartOverride(icon.left + icon.width / 2f, icon.top + icon.height / 2f)

    /** Changes every element of part [name]. A name this drawing does not have changes nothing. */
    inline fun part(
        name: String,
        block: JtPartOverride.() -> Unit,
    ) {
        find(name).block()
    }

    @PublishedApi
    internal fun find(name: String): JtPartOverride {
        val i = icon.partNames.indexOf(name)
        return if (i < 0) unknown else overrides[i]
    }

    internal fun reset() {
        for (o in overrides) o.reset()
    }
}

/** The parsed form of one icon on screen. Everything drawing needs is made here or on first trim, not per frame. */
internal class JtIconArt(
    val icon: JtIconData,
) {
    val scope = JtPartScope(icon)
    val paths: List<Path> =
        icon.parts.map { p ->
            parse(p.path).apply { if (p.evenOdd) fillType = PathFillType.EvenOdd }
        }
    val styles: List<DrawStyle> =
        icon.parts.map { p -> if (p.stroke) Stroke(width = p.strokeWidth, cap = p.cap, join = p.join) else Fill }
    val overrides: List<JtPartOverride> = icon.parts.map { scope.find(it.part) }
    private val measures = arrayOfNulls<List<PathMeasure>>(icon.parts.size)
    private val scratch = Path()

    /** The first [trim] of part [index]. A PathMeasure sees one contour only, so each contour has its own. */
    fun trimmed(
        index: Int,
        trim: Float,
    ): Path {
        val contours = measures[index] ?: measureContours(icon.parts[index].path).also { measures[index] = it }
        var total = 0f
        for (i in contours.indices) total += contours[i].length
        scratch.reset()
        for (i in contours.indices) {
            val m = contours[i]
            m.getSegment(0f, minOf(m.length, total * trim), scratch, true)
        }
        return scratch
    }

    // The generator writes absolute data in which every contour, and nothing else, starts with an M
    private fun measureContours(d: String): List<PathMeasure> =
        d.split("M").filter { it.isNotEmpty() }.map { contour ->
            PathMeasure().apply { setPath(parse("M$contour"), false) }
        }

    private fun parse(d: String): Path = parseJtPath(d)
}

internal fun parseJtPath(d: String): Path = PathParser().parsePathString(d).toPath()

/**
 * One kit drawing in [tint]. [on] gives it the "on" look (selected, in the list, watched), with its coat in [accent]; the
 * change is instant, and JtDipIcon is the one that moves. [size] is its height; a spot drawing's width follows from its own shape. It has no
 * content description: the control around it carries the label. For motion, [parts] adjusts parts by name each frame:
 * `JtIcon(icon) { part("coat") { translateY = 12f * (1f - rise.value) } }`.
 */
@Composable
fun JtIcon(
    icon: JtIconData,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 24.dp,
    on: Boolean = false,
    accent: Color = JellytipPalette.Jelly,
    parts: (JtPartScope.() -> Unit)? = null,
) {
    val drawing = icon.at(size)
    val art = remember(drawing) { JtIconArt(drawing) }
    Canvas(modifier.size(width = size * (icon.width / icon.height), height = size)) {
        art.scope.reset()
        parts?.invoke(art.scope)
        inIconGrid(drawing) { drawParts(art, tint, accent, on) }
    }
}

/** Runs [block] with one unit equal to one grid unit of [icon], centred in this canvas. */
internal inline fun DrawScope.inIconGrid(
    icon: JtIconData,
    block: DrawScope.() -> Unit,
) {
    val unit = minOf(size.width / icon.width, size.height / icon.height)
    val dx = (size.width - icon.width * unit) / 2f - icon.left * unit
    val dy = (size.height - icon.height * unit) / 2f - icon.top * unit
    withTransform({
        translate(dx, dy)
        scale(unit, unit, Offset.Zero)
    }, block)
}

/** Draws every part with whatever is set on the art's scope. Call inside [inIconGrid]. */
internal fun DrawScope.drawParts(
    art: JtIconArt,
    tint: Color,
    accent: Color,
    on: Boolean,
) {
    val parts = art.icon.parts
    for (i in parts.indices) {
        val part = parts[i]
        val o = art.overrides[i]
        val alpha =
            if (!o.alpha.isNaN()) {
                o.alpha.coerceIn(0f, 1f)
            } else if (on) {
                part.onAlpha
            } else {
                part.alpha
            }
        val trim = if (part.stroke) o.trim else 1f
        if (alpha <= 0f || trim <= 0f) continue
        val accented = part.accent == JtAccent.Always || (on && part.accent == JtAccent.WhenOn)
        val color =
            if (o.tint != Color.Unspecified) {
                o.tint
            } else if (accented) {
                accent
            } else {
                tint
            }
        val path = if (trim < 1f) art.trimmed(i, trim) else art.paths[i]
        if (o.moved) {
            withTransform({
                translate(o.translateX, o.translateY)
                scale(o.scaleX, o.scaleY, Offset(o.pivotX, o.pivotY))
            }) {
                drawPath(path, color, alpha = alpha, style = art.styles[i])
            }
        } else {
            drawPath(path, color, alpha = alpha, style = art.styles[i])
        }
    }
}
