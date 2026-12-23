package com.github.damontecres.wholphin.jellytip

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform

/** MEASURING BUILD ONLY: the details scrims exactly as the released app draws them (eb8a42ca). */
@Composable
internal fun BoxScope.LabLiveScrims(
    url: String?,
    reducedMotion: Boolean,
) {
    val scrimState =
        animateFloatAsState(
            JellytipScrim.strength(url),
            if (reducedMotion) snap<Float>() else tween<Float>(400),
            label = "jellytip-scrim",
        )
    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                var cachedS = Float.NaN
                var cachedK = 1f
                var cachedBrush: Brush? = null
                onDrawBehind {
                    if (size.width <= 0f || size.height <= 0f) return@onDrawBehind
                    val s = scrimState.value
                    val brush =
                        if (s == cachedS && cachedBrush != null) {
                            cachedBrush!!
                        } else {
                            val rx = size.width * JellytipScrim.lerp(1.2f, 1.6f, s)
                            val ry = size.height * JellytipScrim.lerp(0.95f, 1.2f, s)
                            cachedK = ry / rx
                            Brush
                                .radialGradient(
                                    0f to DETAILS_NIGHT.copy(alpha = JellytipScrim.lerp(0.88f, 0.95f, s)),
                                    0.32f to DETAILS_NIGHT.copy(alpha = JellytipScrim.lerp(0.55f, 0.85f, s)),
                                    0.62f to Color.Transparent,
                                    center = Offset(0f, size.height),
                                    radius = rx,
                                ).also {
                                    cachedS = s
                                    cachedBrush = it
                                }
                        }
                    val k = cachedK
                    withTransform({ scale(1f, k, pivot = Offset(0f, size.height)) }) {
                        drawRect(
                            brush,
                            topLeft = Offset(0f, size.height - size.height / k),
                            size = Size(size.width, size.height / k),
                        )
                    }
                }
            },
    )
    // One gradient band along the whole bottom (text block, scores and the review all sit in it), denser on bright art:
    // fades in from transparent, so no hard edge and nothing over the top half of the still
    Box(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(JellytipScrim.BAND_HEIGHT_FRACTION)
            .align(Alignment.BottomStart)
            .drawWithCache {
                var cachedS = Float.NaN
                var cachedBand: Brush? = null
                onDrawBehind {
                    val s = scrimState.value
                    val band =
                        if (s == cachedS && cachedBand != null) {
                            cachedBand!!
                        } else {
                            Brush
                                .verticalGradient(
                                    0f to DETAILS_NIGHT.copy(alpha = JellytipScrim.bandAlpha(0f, s)),
                                    0.5f to DETAILS_NIGHT.copy(alpha = JellytipScrim.bandAlpha(0.5f, s)),
                                    1f to DETAILS_NIGHT.copy(alpha = JellytipScrim.bandAlpha(1f, s)),
                                ).also {
                                    cachedS = s
                                    cachedBand = it
                                }
                        }
                    drawRect(band)
                }
            },
    )
}
