package com.github.damontecres.wholphin.jellytip.home

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.damontecres.wholphin.jellytip.kit.JtDipIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.kit.JtPlayOrigin
import com.github.damontecres.wholphin.jellytip.kit.JtPlaySpot
import com.github.damontecres.wholphin.jellytip.kit.JtPress
import com.github.damontecres.wholphin.jellytip.kit.jtPress

/** A hero button: what it says, its kit drawing (null = words only, to keep the row narrow) and what OK does. */
class HeroAction(
    val label: String,
    val icon: JtIconData? = null,
    val run: () -> Unit,
)

/**
 * The kit drawing on a hero button (Home and details): its coat follows when the button gets focus, [on] dips it, and it dips
 * in size when the button's onClick calls [press]. [source] is the button's own.
 */
@Composable
internal fun JellytipActionIcon(
    icon: JtIconData,
    source: InteractionSource,
    press: JtPress,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    size: Dp = 22.dp,
) {
    val focused by source.collectIsFocusedAsState()
    if (icon !== JtIcons.Play) {
        JtDipIcon(icon = icon, on = on, size = size, focused = focused, modifier = modifier.jtPress(press))
        return
    }
    // The Play moment's triangle starts here and takes this icon's place while it is out
    val spot = remember { JtPlaySpot() }
    DisposableEffect(focused) {
        if (focused) JtPlayOrigin.focused = spot
        onDispose { if (JtPlayOrigin.focused === spot) JtPlayOrigin.focused = null }
    }
    JtDipIcon(
        icon = icon,
        on = on,
        size = size,
        focused = focused,
        modifier =
            modifier
                .onGloballyPositioned { spot.at = it }
                .graphicsLayer { alpha = if (JtPlayOrigin.lifted === spot) 0f else 1f }
                .jtPress(press),
    )
}
