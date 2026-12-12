package com.abdownloadmanager.desktop.progresswidget

import androidx.compose.ui.graphics.toArgb
import com.abdownloadmanager.shared.util.ui.MyColors
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** MyIDM (D-043): what a click on the widget does */
internal sealed interface ProgressWidgetAction {
    data object ToggleAll : ProgressWidgetAction
    data object Expand : ProgressWidgetAction
    data class Item(val id: Long, val kind: Kind) : ProgressWidgetAction
    enum class Kind { Toggle, Reconnect, Remove, Details, First }
}

/** what the user opened and points at; the painter adds the places that can be clicked */
internal class ProgressWidgetUi {
    class Area(val bounds: Rectangle2D, val action: ProgressWidgetAction, val tip: String)

    var isExpanded = false
    var openItem: Long? = null
    var scroll = 0.0
    var hovered: ProgressWidgetAction? = null

    /** clicked once, needs a second click */
    var armed: ProgressWidgetAction? = null
    val areas = mutableListOf<Area>()

    // where the part that is being painted lies in the window, and what of it is visible
    var originX = 0
    var originY = 0
    var viewport: Rectangle2D? = null

    fun areaAt(x: Int, y: Int) = areas.lastOrNull { it.bounds.contains(x.toDouble(), y.toDouble()) }

    /** the details of a single download are always open */
    fun isOpen(state: ProgressWidgetState, item: ProgressWidgetItem) = state.items.size == 1 || item.id == openItem

    fun rowHeight(state: ProgressWidgetState, item: ProgressWidgetItem) =
        if (isOpen(state, item)) ROW + item.details.size * DETAIL + 6 else ROW

    fun contentHeight(state: ProgressWidgetState) = state.items.sumOf { rowHeight(state, it) } + 12

    companion object {
        const val ROW = 56.0
        const val DETAIL = 17.0
        const val PANEL_WIDTH = 320
        const val MAX_PANEL_HEIGHT = 360
    }
}

internal enum class ProgressWidgetIcon { First, Pause, Resume, Refresh, Cancel, Up, Down }

internal class ProgressWidgetIcons(colors: MyColors) {
    private val text = Color(colors.onBackground.toArgb())
    private val accent = Color(colors.primary.toArgb())
    val danger = Color(colors.error.toArgb())

    /** draws an icon around ([x], [y]) and registers the place for clicks */
    fun button(
        g: Graphics2D,
        ui: ProgressWidgetUi,
        action: ProgressWidgetAction,
        x: Double,
        y: Double,
        icon: ProgressWidgetIcon,
        tip: String,
        size: Double = 11.0,
        enabled: Boolean = true,
        isOn: Boolean = false,
    ) {
        val hovered = enabled && ui.hovered == action
        if (hovered) {
            g.color = Color(text.red, text.green, text.blue, 36)
            g.fill(Ellipse2D.Double(x - 11, y - 11, 22.0, 22.0))
        }
        g.color = when {
            ui.armed == action -> danger
            isOn -> accent
            else -> Color(text.red, text.green, text.blue, if (!enabled) 70 else if (hovered) 255 else 205)
        }
        draw(g, icon, x, y, size)
        // only the visible part of a row in the scrolled list can be clicked
        val area: Rectangle2D = Rectangle2D.Double(x - 12, y - 12, 24.0, 24.0)
        val visible = ui.viewport?.let { area.createIntersection(it) } ?: area
        if (visible.width > 4 && visible.height > 4) {
            val inWindow = Rectangle2D.Double(visible.x + ui.originX, visible.y + ui.originY, visible.width, visible.height)
            ui.areas += ProgressWidgetUi.Area(inWindow, action, tip)
        }
    }

    private fun draw(g: Graphics2D, icon: ProgressWidgetIcon, x: Double, y: Double, size: Double) {
        val r = size / 2
        val thin = BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        fun line(vararg points: Double) = Path2D.Double().apply {
            moveTo(x + points[0], y + points[1])
            for (i in 2 until points.size step 2) lineTo(x + points[i], y + points[i + 1])
        }
        when (icon) {
            // a lightning bolt, like the priority icon of the main window
            ProgressWidgetIcon.First -> {
                val bolt = line(1.2, -6.0, -4.2, 1.0, -0.6, 1.0, -1.4, 6.0, 4.2, -1.4, 0.5, -1.4)
                bolt.closePath()
                g.fill(bolt)
            }

            ProgressWidgetIcon.Pause -> {
                val bar = size * 0.3
                g.fill(RoundRectangle2D.Double(x - r * 0.8, y - r, bar, size, 1.5, 1.5))
                g.fill(RoundRectangle2D.Double(x + r * 0.8 - bar, y - r, bar, size, 1.5, 1.5))
            }

            ProgressWidgetIcon.Resume -> {
                val triangle = line(-r * 0.65, -r, r, 0.0, -r * 0.65, r)
                triangle.closePath()
                g.fill(triangle)
            }

            ProgressWidgetIcon.Cancel -> {
                g.stroke = thin
                g.draw(line(-3.7, -3.7, 3.7, 3.7))
                g.draw(line(3.7, -3.7, -3.7, 3.7))
            }

            ProgressWidgetIcon.Down, ProgressWidgetIcon.Up -> {
                val d = if (icon == ProgressWidgetIcon.Down) 1.0 else -1.0
                g.stroke = thin
                g.draw(line(-4.2, -2.1 * d, 0.0, 2.1 * d, 4.2, -2.1 * d))
            }

            ProgressWidgetIcon.Refresh -> {
                g.stroke = thin
                val radius = 4.7
                g.draw(Arc2D.Double(x - radius, y - radius, radius * 2, radius * 2, 30.0, 290.0, Arc2D.OPEN))
                val end = 30 * PI / 180
                val tipX = cos(end) * radius
                val tipY = -sin(end) * radius
                g.draw(line(tipX + 0.6, tipY - 3.6, tipX + 0.4, tipY, tipX - 3.2, tipY - 0.2))
            }
        }
    }
}
