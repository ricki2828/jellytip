package com.github.damontecres.wholphin.jellytip

import coil3.Image
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/**
 * How strong the corner scrim behind the hero/details text must be for a given image (0 = base, 1 = maximum).
 * Measured once per image URL when it decodes: mean luminance and spread of the region under the text block
 * (bottom-left 45% x 45%). Bright pastel or busy art (e.g. Moonbeam City) gets a much denser, wider vignette.
 */
object JellytipScrim {
    private val strengths = JellytipKeyedState<String, Float>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun strength(url: String?): Float = url?.let { strengths[it] } ?: 0f

    /** Vignette opacity for [base]..[max] scaled by [strength]. */
    fun lerp(
        base: Float,
        max: Float,
        strength: Float,
    ): Float = base + (max - base) * strength

    /** Scrim strength for a region's mean luminance and spread (both 0..1): bright or busy art asks for the most. */
    internal fun strengthOf(
        mean: Float,
        std: Float,
    ): Float = maxOf(smooth(mean, 0.38f, 0.58f), smooth(std, 0.16f, 0.30f))

    /** Share of the screen height the bottom band covers (it fades in from the top of this band). */
    const val BAND_HEIGHT_FRACTION = 0.5f

    /** Opacity of the bottom band at [stop] (0 = top of the band, 1 = bottom edge) for a scrim [strength]; always rising, 0 at the top. */
    fun bandAlpha(
        stop: Float,
        strength: Float,
    ): Float {
        val bottom = lerp(0.55f, 0.92f, strength)
        return (bottom * stop.coerceIn(0f, 1f) * stop.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    }

    private fun smooth(
        x: Float,
        lo: Float,
        hi: Float,
    ): Float {
        val t = ((x - lo) / (hi - lo)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Offloads GPU->CPU bitmap readback and luminance sampling onto [Dispatchers.Default], deduplicated per URL. */
    fun inspect(
        url: String?,
        image: Image,
    ) {
        if (url == null || strengths.has(url)) return
        if (!inFlight.add(url)) return
        scope.launch {
            try {
                if (strengths.has(url)) return@launch
                val value: Float =
                    runCatching {
                        val w = 64
                        val h = (w * image.height / image.width.coerceAtLeast(1)).coerceIn(8, 256)
                        val bmp = image.toBitmap(w, h)
                        val y0 = (bmp.height * 0.55f).toInt().coerceIn(0, (bmp.height - 1).coerceAtLeast(0))
                        // Under the text block (left 45%) and under the review / scores (right 45%): the denser one decides
                        fun region(
                            xa: Int,
                            xb: Int,
                        ): Float {
                            val rw = (xb - xa).coerceAtLeast(1)
                            val rh = (bmp.height - y0).coerceAtLeast(1)
                            val px = IntArray(rw * rh)
                            bmp.getPixels(px, 0, rw, xa, y0, rw, rh)
                            var sum = 0.0
                            var sumSq = 0.0
                            for (c in px) {
                                val l =
                                    (0.2126f * ((c shr 16) and 0xFF) + 0.7152f * ((c shr 8) and 0xFF) + 0.0722f * (c and 0xFF)) / 255f
                                sum += l
                                sumSq += l * l
                            }
                            val mean = (sum / px.size).toFloat()
                            val std = sqrt((sumSq / px.size - mean * mean).coerceAtLeast(0.0)).toFloat()
                            return strengthOf(mean, std)
                        }
                        maxOf(region(0, (bmp.width * 0.45f).toInt()), region((bmp.width * 0.55f).toInt(), bmp.width))
                    }.getOrDefault(0f)
                strengths[url] = value
            } finally {
                inFlight.remove(url)
            }
        }
    }
}
