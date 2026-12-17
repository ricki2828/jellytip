package com.github.damontecres.wholphin.jellytip.home

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** One gradient layer of a [jellytipBakedGradients] stack: [brush] filling a rect of [size] at the top-left corner. */
class BakedGradient(
    val brush: Brush,
    val size: Size,
)

/**
 * Full-screen gradients (scrims, vignettes, fades) drawn ONCE into a dithered bitmap, which is then blitted every frame.
 *
 * Measured on the Chromecast (16-Dec, lab bisect): each full-screen gradient rect costs the GPU several ms per frame
 * (the hero + stage scrims together ~33 ms of a ~54 ms Home frame), while drawing a full-screen bitmap costs ~1 ms.
 * The bitmap is rebuilt only when the node's size or [key] changes; [key] is read inside the cache block, so pass a
 * state that changes rarely (quantise animated values). Layers are drawn in order, each at (0, 0). [scale] < 1 bakes a
 * smaller bitmap (for smooth gradients) that is drawn stretched to the node with filtering.
 */
fun Modifier.jellytipBakedGradients(
    key: () -> Any?,
    scale: Float = 1f,
    layers: (size: Size, key: Any?) -> List<BakedGradient>,
): Modifier =
    this.drawWithCache {
        val k = key()
        val w = (size.width * scale).roundToInt()
        val h = (size.height * scale).roundToInt()
        if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind {}
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        if (scale != 1f) canvas.scale(w / size.width, h / size.height)
        // Dither like the GPU gradient path does, so dark fades don't band
        val paint = android.graphics.Paint().apply { isDither = true }
        for (layer in layers(size, k)) {
            val brush = layer.brush as? ShaderBrush ?: continue
            if (layer.size.width <= 0f || layer.size.height <= 0f) continue
            paint.shader = brush.createShader(layer.size)
            canvas.drawRect(0f, 0f, layer.size.width, layer.size.height, paint)
        }
        val image = bitmap.asImageBitmap()
        val full = IntSize(size.width.roundToInt(), size.height.roundToInt())
        onDrawBehind {
            if (scale == 1f) drawImage(image) else drawImage(image, dstSize = full, filterQuality = FilterQuality.Low)
        }
    }
