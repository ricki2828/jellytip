package com.github.damontecres.wholphin.jellytip

import android.graphics.Matrix
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import com.github.damontecres.wholphin.jellytip.home.BakedGradient
import com.github.damontecres.wholphin.jellytip.home.jellytipBakedGradients

/**
 * The details still's two gradients: the soft bottom-left vignette, then the band along the bottom. Drawn once into one
 * half-size bitmap, because the still under them drifts for 24 s and every frame of that drift repaints the whole page: on
 * the Chromecast a full-screen gradient costs several ms of GPU per frame, a bitmap about 1 ms (Home's scrims, 17-Dec).
 *
 * @param strength [JellytipScrim.strength] of the still; a new value draws the bitmap again, so never pass an animated one
 */
internal fun Modifier.jellytipDetailsScrims(strength: () -> Float): Modifier =
    jellytipBakedGradients(key = strength, scale = 0.5f) { size, key ->
        detailsScrimBakes++
        detailsScrimLayers(size, key as? Float ?: 0f)
    }

/** How often the bitmap was drawn since the process started (for the test that it is not drawn again without a reason). */
internal var detailsScrimBakes = 0
    private set

internal fun detailsScrimLayers(
    size: Size,
    s: Float,
): List<BakedGradient> {
    val bandTop = size.height * (1f - JellytipScrim.BAND_HEIGHT_FRACTION)
    return listOf(
        BakedGradient(vignette(s), size),
        // Transparent at its first stop, so above the band (where the first colour carries on) it draws nothing
        BakedGradient(
            Brush.verticalGradient(
                0f to DETAILS_NIGHT.copy(alpha = JellytipScrim.bandAlpha(0f, s)),
                0.5f to DETAILS_NIGHT.copy(alpha = JellytipScrim.bandAlpha(0.5f, s)),
                1f to DETAILS_NIGHT.copy(alpha = JellytipScrim.bandAlpha(1f, s)),
                startY = bandTop,
                endY = size.height,
            ),
            size,
        ),
    )
}

/** An ellipse from the bottom-left corner: a circle squeezed in height by the shader's own matrix. */
private fun vignette(s: Float): ShaderBrush =
    object : ShaderBrush() {
        override fun createShader(size: Size): Shader {
            val rx = size.width * JellytipScrim.lerp(1.2f, 1.6f, s)
            val ry = size.height * JellytipScrim.lerp(0.95f, 1.2f, s)
            return RadialGradientShader(
                center = Offset(0f, size.height),
                radius = rx,
                colors =
                    listOf(
                        DETAILS_NIGHT.copy(alpha = JellytipScrim.lerp(0.88f, 0.95f, s)),
                        DETAILS_NIGHT.copy(alpha = JellytipScrim.lerp(0.55f, 0.85f, s)),
                        Color.Transparent,
                    ),
                colorStops = listOf(0f, 0.32f, 0.62f),
            ).apply { setLocalMatrix(Matrix().apply { setScale(1f, ry / rx, 0f, size.height) }) }
        }
    }

internal val DETAILS_NIGHT = Color(0xFF08070C)

/**
 * Whether a settled page hides the app-wide backdrop (`ui/nav/Backdrop`) completely. The GPU has no way to know that, so it
 * painted that backdrop's four full-screen gradients and masked picture under the details still on every frame.
 *
 * A page counts only while it is opaque, covers the whole window and is resumed (not while it moves in or out), so the
 * backdrop is there for every change of page. The backdrop only stops drawing; what it holds does not change.
 */
object JellytipBackdropCover {
    private var covers by mutableIntStateOf(0)

    val hidden: Boolean
        get() = covers > 0

    fun add() {
        covers++
    }

    fun remove() {
        covers = (covers - 1).coerceAtLeast(0)
    }

    /** True when the node lies over all of its window's content. */
    fun coversAll(node: LayoutCoordinates): Boolean {
        val root = node.findRootCoordinates().size
        val b = node.boundsInRoot()
        return root.width > 0 && root.height > 0 && b.left <= 0f && b.top <= 0f && b.right >= root.width && b.bottom >= root.height
    }
}
