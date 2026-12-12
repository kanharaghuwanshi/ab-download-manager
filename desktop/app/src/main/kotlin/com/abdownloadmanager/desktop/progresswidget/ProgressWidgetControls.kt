package com.abdownloadmanager.desktop.progresswidget

import androidx.compose.ui.graphics.toArgb
import com.abdownloadmanager.shared.util.ui.MyColors
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.geom.Arc2D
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

    /** what is being painted fades out, it can't be clicked */
    var isPassive = false

    // where the part that is being painted lies in the window, and what of it is visible
    var originX = 0.0
    var originY = 0.0
    var viewport: Rectangle2D? = null

    fun areaAt(x: Int, y: Int) = areas.lastOrNull { it.bounds.contains(x.toDouble(), y.toDouble()) }

    /** the details of a single download are always open */
    fun isOpen(state: ProgressWidgetState, item: ProgressWidgetItem) = state.items.size == 1 || item.id == openItem

    fun rowHeight(state: ProgressWidgetState, item: ProgressWidgetItem) =
        rowTop(state) + if (isOpen(state, item)) item.details.size * DETAIL + 8 else 0.0

    /** a single download has its name and progress in the header already */
    fun rowTop(state: ProgressWidgetState) = if (state.items.size == 1) SINGLE_ROW else ROW

    fun contentHeight(state: ProgressWidgetState) = state.items.sumOf { rowHeight(state, it) } + 8

    companion object {
        const val ROW = 50.0
        const val SINGLE_ROW = 34.0
        const val DETAIL = 17.0

        /** the opened card: as wide as the bar, its header looks the same */
        const val CARD_WIDTH = 320
        const val HEADER_HEIGHT = 64
        const val MAX_LIST_HEIGHT = 340

        /** a lower list is still opening */
        const val MIN_LIST_HEIGHT_FOR_SCROLLBAR = 75.0
    }
}

internal enum class ProgressWidgetIcon { First, Pause, Resume, Refresh, Cancel, Expand }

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
        /** [ProgressWidgetIcon.Expand]: 0 = points down, 1 = up */
        turn: Double = 0.0,
    ) {
        val hovered = !ui.isPassive && enabled && ui.hovered == action
        if (hovered) {
            g.color = Color(text.red, text.green, text.blue, 26)
            g.fill(RoundRectangle2D.Double(x - 10, y - 10, 20.0, 20.0, 10.0, 10.0))
        }
        g.color = when {
            ui.armed == action -> danger
            isOn -> accent
            else -> Color(text.red, text.green, text.blue, if (!enabled) 50 else if (hovered) 255 else if (icon == ProgressWidgetIcon.Expand) 100 else 150)
        }
        draw(g, icon, x, y, size, turn)
        if (ui.isPassive) return
        // only the visible part of a row in the scrolled list can be clicked
        val area: Rectangle2D = Rectangle2D.Double(x - 11, y - 12, 22.0, 24.0)
        val visible = ui.viewport?.let { area.createIntersection(it) } ?: area
        if (visible.width > 4 && visible.height > 4) {
            val inWindow = Rectangle2D.Double(visible.x + ui.originX, visible.y + ui.originY, visible.width, visible.height)
            ui.areas += ProgressWidgetUi.Area(inWindow, action, tip)
        }
    }

    private fun draw(g: Graphics2D, icon: ProgressWidgetIcon, x: Double, y: Double, size: Double, turn: Double) {
        val r = size / 2
        val thin = BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        fun line(vararg points: Double) = Path2D.Double().apply {
            moveTo(x + points[0], y + points[1])
            for (i in 2 until points.size step 2) lineTo(x + points[i], y + points[i + 1])
        }
        when (icon) {
            // a lightning bolt, like the priority icon of the main window
            ProgressWidgetIcon.First -> {
                val bolt = line(1.1, -5.4, -3.8, 0.9, -0.5, 0.9, -1.3, 5.4, 3.8, -1.3, 0.5, -1.3)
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
                g.draw(line(-3.2, -3.2, 3.2, 3.2))
                g.draw(line(3.2, -3.2, -3.2, 3.2))
            }

            ProgressWidgetIcon.Expand -> {
                val d = 1.0 - 2 * turn
                g.stroke = BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(line(-3.2, -1.6 * d, 0.0, 1.6 * d, 3.2, -1.6 * d))
            }

            ProgressWidgetIcon.Refresh -> {
                g.stroke = thin
                val radius = 4.3
                g.draw(Arc2D.Double(x - radius, y - radius, radius * 2, radius * 2, 30.0, 290.0, Arc2D.OPEN))
                val end = 30 * PI / 180
                val tipX = cos(end) * radius
                val tipY = -sin(end) * radius
                g.draw(line(tipX + 0.6, tipY - 3.6, tipX + 0.4, tipY, tipX - 3.2, tipY - 0.2))
            }
        }
    }
}
