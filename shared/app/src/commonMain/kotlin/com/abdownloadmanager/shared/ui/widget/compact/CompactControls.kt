package com.abdownloadmanager.shared.ui.widget.compact

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors

/**
 * MyIDM: the flat look after shadcn/ui (filled inputs and selects with a thin border, small solid switch, rows separated by
 * thin lines instead of cards). On for the whole desktop app (PlatformThemeDefinitions.desktop.kt); Android keeps the normal look.
 */
val LocalCompactControls = staticCompositionLocalOf { false }

/** shadcn's "secondary"/"input" fill: follows the theme, light or dark */
val compactControlBackground: Color
    @Composable
    get() = myColors.onBackground / 0.08f

/** shadcn's "border": thin lines around controls, cards and between rows */
val compactBorderColor: Color
    @Composable
    get() = myColors.onBackground / 0.1f
