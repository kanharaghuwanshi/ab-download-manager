package com.abdownloadmanager.shared.ui.widget.compact

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors

/**
 * MyIDM: the flat look of settings pages, after shadcn/ui (filled borderless inputs and selects, small solid switch, rows
 * separated by thin lines instead of cards). Off by default, so every other screen and Android keep the normal look.
 */
val LocalCompactControls = staticCompositionLocalOf { false }

/** shadcn's "secondary"/"input" fill: follows the theme, light or dark */
val compactControlBackground: Color
    @Composable
    get() = myColors.onBackground / 0.08f
