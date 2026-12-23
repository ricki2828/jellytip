package com.github.damontecres.wholphin.jellytip

import android.graphics.Matrix
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import com.github.damontecres.wholphin.jellytip.home.BakedGradient
import com.github.damontecres.wholphin.jellytip.home.jellytipBakedGradients

/**
 * The details still's two gradients: the soft bottom-left vignette, then the band along the bottom. Drawn once into one
 * half-size bitmap, because the still under them drifts for 24 s and every frame of that drift repaints the whole page: on
 * the living-room Chromecast that took the page from 280 to 490 frames in 8 s, 57 to 32 ms of GPU each (23-Dec).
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
