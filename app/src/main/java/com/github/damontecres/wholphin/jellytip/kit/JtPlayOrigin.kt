package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot

/** A Play icon on a button, and where it is. */
internal class JtPlaySpot {
    var at: LayoutCoordinates? = null
}

/**
 * The Play icon of the button that has focus: the triangle of the Play moment grows from it, and it is hidden while the triangle
 * is out. None (a tile, a menu line) = the triangle grows in the middle. Main thread only.
 */
internal object JtPlayOrigin {
    var focused: JtPlaySpot? = null

    var lifted by mutableStateOf<JtPlaySpot?>(null)

    fun bounds(): Rect? = focused?.at?.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { it.width > 0f && it.height > 0f }
}
