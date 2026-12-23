package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily

private const val COLUMNS = 4
private val SIZES = listOf(16.dp, 24.dp, 48.dp)

/** How many icons fit one 960 x 540 dp screen without the spots and tokens. */
const val JT_GALLERY_PAGE = 12

/** An empty-state drawing with a box of its own, not a 24-unit icon. */
val JtIconData.isSpot: Boolean
    get() = width != 24f

/**
 * Every icon at 16 (its small drawing), 24 and 48 dp, off above on, on the void and on the cream focus fill, with its name;
 * then the spot drawings and the tokens.
 * For looking at only (it does not scroll or take focus) and not in navigation.
 */
@Composable
fun JtKitGallery(
    modifier: Modifier = Modifier,
    icons: List<JtIconData> = JtIcons.All,
    showTokens: Boolean = true,
) {
    Column(
        modifier.background(JellytipPalette.Night).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icons.filter { !it.isSpot }.chunked(COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { GalleryCell(it) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            icons.filter { it.isSpot }.forEach { spot ->
                Column {
                    JtIcon(spot, tint = JellytipPalette.Vanilla, size = 120.dp)
                    Label(spot.name)
                }
            }
        }
        if (showTokens) {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                TokenColumn(JtDuration.All.map { (name, ms) -> "$name  $ms ms" })
                TokenColumn(JtEase.All.map { (name, ease) -> "$name  $ease" })
                TokenColumn(JtRadius.All.map { (name, radius) -> "$name  $radius" })
            }
        }
    }
}

@Composable
private fun GalleryCell(icon: JtIconData) {
    Column(Modifier.width(222.dp)) {
        Row {
            IconSet(icon, JellytipPalette.Vanilla, Modifier)
            IconSet(
                icon,
                JellytipPalette.Night,
                Modifier.background(JellytipFocus.Cream, RoundedCornerShape(JtRadius.Md)),
            )
        }
        Label(icon.name)
    }
}

@Composable
private fun IconSet(
    icon: JtIconData,
    tint: Color,
    modifier: Modifier,
) {
    Column(modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(false, true).forEach { on ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SIZES.forEach { JtIcon(icon, tint = tint, size = it, on = on) }
            }
        }
    }
}

@Composable
private fun TokenColumn(lines: List<String>) {
    Column { lines.forEach { Label(it) } }
}

@Composable
private fun Label(text: String) {
    Text(text, color = JellytipPalette.Vanilla.copy(alpha = 0.64f), fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1)
}
