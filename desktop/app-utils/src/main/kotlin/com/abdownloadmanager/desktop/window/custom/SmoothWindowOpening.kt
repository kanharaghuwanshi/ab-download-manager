package com.abdownloadmanager.desktop.window.custom

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.FrameWindowScope
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Color
import java.awt.GraphicsDevice.WindowTranslucency

private const val FADE_MILLIS = 160f

/**
 * MyIDM: runs before the native window exists. The background is set here because the default one (white) is visible for a
 * moment until the first frame is drawn, and the window starts fully transparent so [SmoothWindowOpening] can fade it in.
 * Only undecorated windows can change their opacity.
 */
internal fun ComposeWindow.prepareSmoothOpening(background: Color, undecorated: Boolean) {
    this.background = background
    val canFade = undecorated && Platform.isWindows() &&
            graphicsConfiguration.device.isWindowTranslucencySupported(WindowTranslucency.TRANSLUCENT)
    if (canFade) {
        isUndecorated = true
        opacity = 0f
    }
}

/** MyIDM: fades the window in once it is on the screen. Driven by a timer: frames may not tick while it is not visible. */
@Composable
internal fun FrameWindowScope.SmoothWindowOpening() {
    LaunchedEffect(window) {
        if (window.opacity >= 1f) return@LaunchedEffect
        withContext(Dispatchers.Main) {
            try {
                while (!window.isShowing) delay(5)
                // let the first heavy layout/draw finish, so the fade itself doesn't skip
                delay(16)
                val start = System.nanoTime()
                while (true) {
                    val progress = ((System.nanoTime() - start) / 1_000_000f / FADE_MILLIS).coerceAtMost(1f)
                    window.opacity = LinearOutSlowInEasing.transform(progress)
                    if (progress >= 1f) break
                    delay(8)
                }
            } finally {
                // never leave an invisible window behind
                if (window.isDisplayable) window.opacity = 1f
            }
        }
    }
}
