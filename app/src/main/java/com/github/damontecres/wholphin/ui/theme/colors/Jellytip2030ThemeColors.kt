package com.github.damontecres.wholphin.ui.theme.colors

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.darkColorScheme
import androidx.tv.material3.lightColorScheme
import com.github.damontecres.wholphin.ui.theme.ThemeColors

/**
 * Jellytip System 2030 — Canonical Obsidian Editorial ThemeColors.
 * Mirrors `web/src/styles/tokens.css` 1-to-1 and permanently eliminates stock Wholphin purple bleed
 * across Settings, ContextMenu, Library tabs, and system dialogs.
 */
val Jellytip2030ThemeColors =
    object : ThemeColors {
        private val bgVoid = Color(0xFF08080A)
        private val surface1 = Color(0xFF111114)
        private val surface2 = Color(0xFF18181D)
        private val surface3 = Color(0xFF222229)
        private val inkPrimary = Color(0xFFF2F0EC)
        private val inkSecondary = Color(0xA3F2F0EC)
        private val inkOnFocus = Color(0xFF08080A)
        private val borderHairline = Color(0x14FFFFFF)
        private val borderElevated = Color(0x24FFFFFF)
        private val borderFocusRim = Color(0xEBF2F0EC)
        private val accentJelly = Color(0xFFE2264D)
        private val accentJellySoft = Color(0x29E2264D)
        private val accentGold = Color(0xFFE8B838)
        private val danger = Color(0xFFEF4444)
        private val scrim = Color(0xB808080A)

        override val darkSchemeMaterial: ColorScheme =
            androidx.compose.material3.darkColorScheme(
                primary = inkPrimary,
                onPrimary = inkOnFocus,
                primaryContainer = surface3,
                onPrimaryContainer = inkPrimary,
                secondary = accentJelly,
                onSecondary = inkPrimary,
                secondaryContainer = accentJellySoft,
                onSecondaryContainer = inkPrimary,
                tertiary = accentGold,
                onTertiary = inkOnFocus,
                error = danger,
                onError = inkPrimary,
                errorContainer = Color(0xFF4C1118),
                onErrorContainer = inkPrimary,
                background = bgVoid,
                onBackground = inkPrimary,
                surface = surface1,
                onSurface = inkPrimary,
                surfaceVariant = surface2,
                onSurfaceVariant = inkSecondary,
                outline = borderElevated,
                outlineVariant = borderHairline,
                scrim = scrim,
                inverseSurface = inkPrimary,
                inverseOnSurface = inkOnFocus,
                inversePrimary = inkPrimary,
            )

        override val darkScheme =
            darkColorScheme(
                primary = inkPrimary,
                onPrimary = inkOnFocus,
                primaryContainer = surface3,
                onPrimaryContainer = inkPrimary,
                secondary = accentJelly,
                onSecondary = inkPrimary,
                secondaryContainer = accentJellySoft,
                onSecondaryContainer = inkPrimary,
                tertiary = accentGold,
                onTertiary = inkOnFocus,
                error = danger,
                onError = inkPrimary,
                errorContainer = Color(0xFF4C1118),
                onErrorContainer = inkPrimary,
                background = bgVoid,
                onBackground = inkPrimary,
                surface = surface1,
                onSurface = inkPrimary,
                surfaceVariant = surface2,
                onSurfaceVariant = inkSecondary,
                scrim = scrim,
                inverseSurface = inkPrimary,
                inverseOnSurface = inkOnFocus,
                inversePrimary = inkPrimary,
                border = borderFocusRim,
            )

        // Jellytip TV is strictly dark cinema mode; light schemes alias cleanly to obsidian dark.
        override val lightSchemeMaterial: ColorScheme = darkSchemeMaterial
        override val lightScheme =
            lightColorScheme(
                primary = inkPrimary,
                onPrimary = inkOnFocus,
                primaryContainer = surface3,
                onPrimaryContainer = inkPrimary,
                secondary = accentJelly,
                onSecondary = inkPrimary,
                secondaryContainer = accentJellySoft,
                onSecondaryContainer = inkPrimary,
                tertiary = accentGold,
                onTertiary = inkOnFocus,
                error = danger,
                onError = inkPrimary,
                errorContainer = Color(0xFF4C1118),
                onErrorContainer = inkPrimary,
                background = bgVoid,
                onBackground = inkPrimary,
                surface = surface1,
                onSurface = inkPrimary,
                surfaceVariant = surface2,
                onSurfaceVariant = inkSecondary,
                scrim = scrim,
                inverseSurface = inkPrimary,
                inverseOnSurface = inkOnFocus,
                inversePrimary = inkPrimary,
                border = borderFocusRim,
            )
    }
