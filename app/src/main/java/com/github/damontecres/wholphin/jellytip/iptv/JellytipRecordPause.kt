package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlin.math.roundToInt
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily

/** Plain words for "the recorder is below its disk floor", from the server's `space` answer (never its internal reason string). */
object JellytipRecordPause {
    /** Paused = the server said it cannot record now. No `space` (older server, no answer) = nothing to say. */
    fun paused(space: IptvSpace?): Boolean = space != null && !space.canRecord

    /** The one sentence for a button or a banner. */
    fun headline(space: IptvSpace?): String? {
        if (!paused(space)) return null
        val s = space!!
        return when {
            s.capGb > 0 && s.usedGb >= s.capGb -> "Recording is paused. The recordings limit is reached."
            s.freeGb == null -> "Recording is paused. The server can't tell how much space is left."
            else -> "Recording is paused. The server is low on space."
        }
    }

    /** "It has 32 GB free and needs 40 GB. Free up space to record again." when both numbers are known and it is a space pause. */
    fun detail(space: IptvSpace?): String? {
        if (!paused(space)) return null
        val s = space!!
        val free = s.freeGb ?: return null
        val need = s.minFreeGb ?: return null
        if (s.capGb > 0 && s.usedGb >= s.capGb) return null
        return "It has about ${free.roundToInt()} GB free and needs about ${need.roundToInt()} GB. Free up space to record again."
    }

    /** "9 auto-recordings skipped for space since 1 Nov" only when the server sends the optional count. */
    fun skipped(space: IptvSpace?): String? {
        val n = space?.skippedCount ?: return null
        val since = space.skippedSince?.takeIf { it.isNotBlank() }?.let { " since $it" } ?: ""
        return "$n auto-recording${if (n == 1) "" else "s"} skipped for space$since"
    }

    /** Label of a Record action while paused. */
    const val RECORD_PAUSED = "Record (paused)"
}

/** The banner shown above recordings and the Game Centre while the recorder is paused; draws nothing otherwise. */
@Composable
fun JellytipRecordPausedBanner(
    space: IptvSpace?,
    modifier: Modifier = Modifier,
) {
    val head = JellytipRecordPause.headline(space) ?: return
    val gold = Color(0xFFFFC53D)
    val shape = RoundedCornerShape(12.dp)
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .background(gold.copy(alpha = 0.10f), shape)
                .border(BorderStroke(1.dp, gold.copy(alpha = 0.7f)), shape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text =
                buildAnnotatedString {
                    withStyle(SpanStyle(color = gold, fontWeight = FontWeight.SemiBold)) { append(head) }
                    JellytipRecordPause.detail(space)?.let {
                        append("  ")
                        withStyle(SpanStyle(color = JellytipPalette.Vanilla)) { append(it) }
                    }
                },
            fontFamily = JellytipFontFamily,
            fontSize = 16.sp,
        )
        JellytipRecordPause.skipped(space)?.let {
            Text(it, color = JellytipPalette.Vanilla.copy(alpha = 0.65f), fontFamily = JellytipFontFamily, fontSize = 13.sp)
        }
    }
}
