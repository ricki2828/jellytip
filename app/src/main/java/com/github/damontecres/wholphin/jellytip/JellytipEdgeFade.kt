package com.github.damontecres.wholphin.jellytip

import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Softens the bottom [height] of a scrolling list while there is more below it, so a row is never cut by a hard line. At the end of
 * the list nothing is faded: the last row stays fully readable. Draw only: focus, scrolling and layout are untouched.
 */
fun Modifier.jellytipBottomFade(
    state: LazyListState,
    height: Dp = 24.dp,
): Modifier =
    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            // Only the row that is cut off fades: the last row, and a focused one (always whole), stay clear
            val info = state.layoutInfo
            val cut = info.visibleItemsInfo.lastOrNull()?.takeIf { it.offset + it.size > info.viewportEndOffset }
            val h = cut?.let { height.toPx().coerceAtMost((info.viewportEndOffset - it.offset).toFloat()) } ?: 0f
            if (h > 0f) {
                val top = size.height - h
                drawRect(
                    brush = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = top, endY = size.height),
                    topLeft = Offset(0f, top),
                    size = Size(size.width, h),
                    blendMode = BlendMode.DstIn,
                )
            }
        }

/** The one focus sign of a text field: the 1.5 dp ivory rim every focused tile has ([error] while what is typed cannot be used, thicker with focus). */
fun Modifier.jellytipInputRim(
    focused: Boolean,
    invalid: Boolean,
    error: Color,
    shape: Shape,
): Modifier =
    when {
        invalid -> border(if (focused) 3.dp else 1.5.dp, error, shape)
        focused -> border(1.5.dp, JellytipFocus.Cream, shape)
        else -> this
    }
