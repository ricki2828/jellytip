package com.github.damontecres.wholphin.jellytip

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.em
import kotlin.math.cos
import kotlin.math.sin

/**
 * Small source marks for the score line (IMDb, Rotten Tomatoes, Metacritic, Trakt, Letterboxd), drawn as vectors on a Canvas and
 * embedded in the text as inline content so they scale with the text. Simplified recreations, one visual weight (about 0.8 em).
 */
internal const val LB_MARK_ID = "lb"
private const val H = 0.8f // em: common height of every mark

// System 2030 Monochrome silver/ivory marks — film stills carry the color; only personal ★ ratings use gold.
private val MONO_FILL = Color(0xC2F2F0EC) // 76% warm ivory
private val MONO_SOFT = Color(0x8AF2F0EC) // 54% warm ivory
private val MONO_INK = Color(0xFF08080A)
private val IMDB = MONO_FILL
private val RT_RED = MONO_FILL
private val RT_GREEN = MONO_SOFT
private val RT_STEM = MONO_SOFT
private val POPCORN = MONO_SOFT
private val TRAKT = MONO_FILL

internal fun mcId(score: Int) = "mc_${score.coerceIn(0, 100)}"

private fun mark(
    widthEm: Float,
    draw: @Composable (Modifier) -> Unit,
) = InlineTextContent(
    Placeholder(widthEm.em, H.em, PlaceholderVerticalAlign.TextCenter),
) { draw(Modifier.fillMaxSize()) }

private fun DrawScope.label(
    tm: TextMeasurer,
    text: String,
    color: Color,
    fontPx: Float,
    weight: FontWeight = FontWeight.Black,
) {
    val r = tm.measure(AnnotatedString(text), TextStyle(color = color, fontSize = fontPx.toSp(), fontWeight = weight))
    drawText(r, topLeft = Offset((size.width - r.size.width) / 2f, (size.height - r.size.height) / 2f))
}

private fun DrawScope.tomato(fresh: Boolean) {
    val d = size.height
    if (fresh) {
        drawCircle(RT_RED, radius = d * 0.44f, center = Offset(size.width / 2f, d * 0.58f))
        val leaf =
            Path().apply {
                moveTo(size.width / 2f, d * 0.30f)
                lineTo(size.width / 2f - d * 0.20f, d * 0.12f)
                lineTo(size.width / 2f - d * 0.04f, d * 0.20f)
                lineTo(size.width / 2f, d * 0.02f)
                lineTo(size.width / 2f + d * 0.06f, d * 0.20f)
                lineTo(size.width / 2f + d * 0.22f, d * 0.10f)
                close()
            }
        drawPath(leaf, RT_STEM)
    } else {
        // Rotten: green splat, a blob with drips
        val c = Offset(size.width / 2f, d * 0.52f)
        drawCircle(RT_GREEN, radius = d * 0.30f, center = c)
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0 + 12.0)
            val len = if (i % 2 == 0) 0.40f else 0.33f
            drawCircle(RT_GREEN, radius = d * 0.13f, center = Offset(c.x + cos(a).toFloat() * d * len, c.y + sin(a).toFloat() * d * len))
        }
    }
}

private fun DrawScope.popcorn(upright: Boolean) {
    val w = size.width
    val h = size.height
    fun bucket() {
        val p =
            Path().apply {
                moveTo(w * 0.14f, h * 0.38f)
                lineTo(w * 0.86f, h * 0.38f)
                lineTo(w * 0.74f, h * 0.98f)
                lineTo(w * 0.26f, h * 0.98f)
                close()
            }
        drawPath(p, RT_RED)
        drawRect(Color.White, Offset(w * 0.44f, h * 0.38f), Size(w * 0.12f, h * 0.60f))
        listOf(0.26f to 0.30f, 0.46f to 0.22f, 0.66f to 0.30f, 0.36f to 0.36f, 0.58f to 0.36f).forEach { (x, y) ->
            drawCircle(POPCORN, radius = h * 0.15f, center = Offset(w * x, h * y))
        }
    }
    if (upright) bucket() else rotate(-32f, pivot = Offset(w * 0.5f, h * 0.9f)) { bucket() }
}

private fun DrawScope.trakt() {
    val d = size.height
    drawCircle(TRAKT, radius = d / 2f, center = Offset(size.width / 2f, d / 2f))
    val check =
        Path().apply {
            moveTo(size.width / 2f - d * 0.22f, d * 0.52f)
            lineTo(size.width / 2f - d * 0.05f, d * 0.68f)
            lineTo(size.width / 2f + d * 0.25f, d * 0.34f)
        }
    drawPath(check, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(width = d * 0.13f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

private fun DrawScope.letterboxd() {
    val d = size.height
    val r = d / 2f
    listOf(0.55f, 0.78f, 0.96f).forEachIndexed { i, alpha ->
        drawCircle(Color(0xFFF2F0EC).copy(alpha = alpha), radius = r * 0.88f, center = Offset(r + i * d * 0.56f, r))
    }
}

private fun metacriticColor(score: Int) =
    if (score >= 61) MONO_FILL else MONO_SOFT

@Composable
private fun MetacriticBox(
    modifier: Modifier,
    score: Int,
) {
    val tm = rememberTextMeasurer()
    Canvas(modifier) {
        drawRoundRect(metacriticColor(score), cornerRadius = CornerRadius(size.height * 0.16f))
        label(tm, score.toString(), Color.Black, size.height * 0.62f)
    }
}

/** All inline marks, keyed by id; pass as `inlineContent` to any Text showing a score line. */
internal val LetterboxdInline: Map<String, InlineTextContent> =
    buildMap {
        put(LB_MARK_ID, mark(H * 2.0f) { m -> Canvas(m) { letterboxd() } })
        put("imdb", mark(H * 2.15f) { m ->
            val tm = rememberTextMeasurer()
            Canvas(m) {
                drawRoundRect(IMDB, cornerRadius = CornerRadius(size.height * 0.2f))
                label(tm, "IMDb", Color.Black, size.height * 0.56f)
            }
        })
        put("rt_fresh", mark(H) { m -> Canvas(m) { tomato(true) } })
        put("rt_rotten", mark(H) { m -> Canvas(m) { tomato(false) } })
        put("aud_up", mark(H * 0.9f) { m -> Canvas(m) { popcorn(true) } })
        put("aud_tip", mark(H * 0.9f) { m -> Canvas(m) { popcorn(false) } })
        put("trakt", mark(H) { m -> Canvas(m) { trakt() } })
        for (n in 0..100) put(mcId(n), mark(H) { m -> MetacriticBox(m, n) })
    }

/**
 * Alternate text of every mark: invisible. Android's ellipsis cuts a line at a placeholder by dropping the span and
 * drawing what is under it, so a long score line ending in "…" showed a literal "LB" (30-Oct, Ricki); Text with
 * [MarkText] also never ellipsizes, this is the second guard.
 */
private const val MARK_ALT = "\u200B"

internal fun AnnotatedString.Builder.appendLbMark() {
    appendInlineContent(LB_MARK_ID, MARK_ALT)
    append(" ")
}

/** [alt] names the mark for readers of this code; what is drawn under it is invisible ([MARK_ALT]). */
@Suppress("UNUSED_PARAMETER")
internal fun AnnotatedString.Builder.appendMark(
    id: String,
    alt: String,
) {
    appendInlineContent(id, MARK_ALT)
    append(" ")
}

/** A Rotten Tomatoes source (the Critics Consensus quote): `rt`, `rottentomatoes`, `rt_consensus`… */
internal fun isRtSource(source: String) = source.startsWith("rt") || source.startsWith("rotten")

/**
 * A quote's attribution: "— author on Letterboxd" / "on TMDB", or the tomato mark ([mark] = `rt_fresh` / `rt_rotten`,
 * fresh when unknown) + "Rotten Tomatoes Critics Consensus".
 */
internal fun AnnotatedString.Builder.appendQuoteSource(
    source: String,
    author: String,
    mark: String? = null,
) {
    if (isRtSource(source)) {
        appendMark(if (mark == "rt_rotten") "rt_rotten" else "rt_fresh", "RT")
        append("Rotten Tomatoes Critics Consensus")
        return
    }
    append("\u2014 ${author.ifBlank { "a reviewer" }} on ${if (source == "tmdb") "TMDB" else "Letterboxd"}")
}

/**
 * The one way to show text built with [appendMark] / [appendLbMark] (score lines, chips, review and quote sources): the
 * marks' inline content always attached, and clipped instead of ellipsized (an ellipsis at a mark shows its alt text).
 */
@Composable
internal fun MarkText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = androidx.tv.material3.LocalTextStyle.current,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    maxLines: Int = 1,
) {
    androidx.tv.material3.Text(
        text = text,
        modifier = modifier,
        color = color,
        style = style,
        fontSize = fontSize,
        inlineContent = LetterboxdInline,
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
    )
}
