package com.abdownloadmanager.desktop.window.custom

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Window

/**
 * MyIDM (D-046): Windows 11 itself rounds our undecorated windows and draws their border and shadow. A border drawn in Compose
 * can't follow the rounded corners.
 */
internal object RoundedWindowFrame {
    @Suppress("FunctionName")
    private interface DwmApi : Library {
        fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int
    }

    private val dwm by lazy {
        runCatching { Native.load("dwmapi", DwmApi::class.java) }.getOrNull()
    }

    val isSupported: Boolean by lazy {
        Platform.isWindows() && System.getProperty("os.name").orEmpty().contains("11") && dwm != null
    }

    /** the window must have its native peer */
    fun apply(window: Window, border: Color) {
        if (!isSupported || !window.isDisplayable) return
        runCatching {
            val handle = Native.getWindowPointer(window)
            set(handle, DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND)
            set(handle, DWMWA_BORDER_COLOR, border.red or (border.green shl 8) or (border.blue shl 16))
        }
    }

    private fun set(handle: Pointer, attribute: Int, value: Int) {
        dwm?.DwmSetWindowAttribute(handle, attribute, IntByReference(value), Int.SIZE_BYTES)
    }

    private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
    private const val DWMWA_BORDER_COLOR = 34
    private const val DWMWCP_ROUND = 2
}

/**
 * MyIDM: with a display scale like 125 % the drawing surface can be a few pixels larger than the window and leaves a strip at
 * the top, which had the default light gray of AWT: a white line. Everything below the window gets the theme's background.
 */
internal fun Component.setBackgroundOfAll(color: Color) {
    background = color
    if (this is Container) components.forEach { it.setBackgroundOfAll(color) }
}
