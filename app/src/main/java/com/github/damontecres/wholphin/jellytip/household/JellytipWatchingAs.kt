package com.github.damontecres.wholphin.jellytip.household

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily

/** "B  Watching as Bo": whose list and marks the page shows. Nothing without a name. The app's own clock stays beside it. */
@Composable
fun JellytipWatchingAs(
    name: String?,
    modifier: Modifier = Modifier,
) {
    val n = name?.let { Household.shownName(it) }?.takeIf { it.isNotEmpty() } ?: return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier.testTag("watching-as")) {
        Box(Modifier.size(22.dp).border(1.5.dp, JellytipPalette.Jelly, CircleShape), contentAlignment = Alignment.Center) {
            Text(n.take(1).uppercase(), color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Text(
            "Watching as $n",
            color = JellytipPalette.Vanilla.copy(alpha = 0.85f),
            fontFamily = JellytipFontFamily,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
