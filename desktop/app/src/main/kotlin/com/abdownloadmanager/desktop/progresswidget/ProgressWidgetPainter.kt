package com.abdownloadmanager.desktop.progresswidget

import java.awt.AlphaComposite
import androidx.compose.ui.graphics.toArgb
import com.abdownloadmanager.shared.util.ui.MyColors
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import javax.swing.text.StyleContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** one download in the opened list */
data class ProgressWidgetItem(
    val id: Long,
    val name: String,
    val percent: Int?,
    /** speed and time left, or "Paused", "Failed"… */
    val summary: String,
    val isActive: Boolean,
    /** false = pausing loses what was downloaded */
    val canContinueLater: Boolean,
    /** place in the priority list, 0 = not in it */
    val priority: Int,
    val isBoosted: Boolean,
    /** label to value */
    val details: List<Pair<String, String>>,
)

data class ProgressWidgetState(
    val title: String,
    /** null = the size is not known */
    val percent: Int?,
    val speed: Long,
    val speedText: String,
    val sizeText: String,
    val timeLeft: String?,
    /** in place of the speed, e.g. "Completed" */
    val message: String? = null,
    /** bytes per second, one value per second, the newest last */
    val history: List<Long> = emptyList(),
    /** nothing runs, the button resumes */
    val isPaused: Boolean = false,
    val items: List<ProgressWidgetItem> = emptyList(),
) {
    val percentText get() = percent?.let { "$it%" } ?: "…"
}

/** MyIDM (D-043): draws the widget with plain Java2D; a second GPU surface is not needed for a few lines of text */
internal class ProgressWidgetPainter(colors: MyColors) {
    private val icons = ProgressWidgetIcons(colors)
    private val background = Color(colors.background.toArgb())
    private val text = Color(colors.onBackground.toArgb())
    private val muted = text.alpha(0.62f)
    private val line = text.alpha(0.12f)
    private val accent = Color(colors.primary.toArgb())
    private val onAccent = Color(colors.onPrimary.toArgb())
    private val success = Color(colors.success.toArgb())

    /** where the card is drawn in the window, see [ProgressWidgetWindow] */
    class Place(
        /** the template */
        val closed: Rectangle2D,
        /** the card with the list */
        val open: Rectangle2D,
        /** 0 = closed, 1 = open, anything between while it changes */
        val openness: Double,
    ) {
        fun card(): Rectangle2D {
            fun mix(from: Double, to: Double) = from + (to - from) * openness
            return Rectangle2D.Double(
                mix(closed.x, open.x), mix(closed.y, open.y), mix(closed.width, open.width), mix(closed.height, open.height),
            )
        }
    }

    /**
     * One card in every state: the template grows into a header with the list below it.
     * [gaugeSpeed] is the speed the needle points at (animated), [gaugeMax] the end of its scale
     */
    fun paint(
        g: Graphics2D,
        template: ProgressWidgetTemplate,
        state: ProgressWidgetState,
        gaugeSpeed: Double,
        gaugeMax: Double,
        ui: ProgressWidgetUi,
        place: Place,
    ) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        val t = place.openness
        val card = place.card()
        val closedArc = when (template) {
            ProgressWidgetTemplate.Pill, ProgressWidgetTemplate.Ring -> template.height.toDouble()
            else -> CARD_ARC
        }
        val arc = closedArc + (CARD_ARC - closedArc) * t
        val shape = RoundRectangle2D.Double(card.x + 0.5, card.y + 0.5, card.width - 1, card.height - 1, arc, arc)
        g.color = background
        g.fill(shape)

        fun part(x: Double, y: Double, alpha: Double, isPassive: Boolean, draw: (Graphics2D) -> Unit) {
            if (alpha <= 0.01) return
            val part = g.create() as Graphics2D
            part.clip(card)
            part.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha.coerceIn(0.0, 1.0).toFloat())
            part.translate(x, y)
            ui.isPassive = isPassive
            ui.originX = x
            ui.originY = y
            draw(part)
            ui.isPassive = false
            part.dispose()
        }

        val listHeight = card.height - ProgressWidgetUi.HEADER_HEIGHT
        if (template == ProgressWidgetTemplate.Bar) {
            // its header doesn't change at all
            part(card.x, card.y, 1.0, false) { header(it, state, ui, card.width, t) }
            part(card.x, card.y, t, t < 0.5) { list(it, state, ui, card.width, listHeight) }
        } else {
            part(place.closed.x, place.closed.y, 1 - t * 1.6, t >= 0.5) {
                template(it, template, state, gaugeSpeed, gaugeMax, ui)
            }
            part(place.open.x, card.y, t * 1.6 - 0.6, t < 0.5) {
                header(it, state, ui, place.open.width, 1.0)
                list(it, state, ui, place.open.width, listHeight)
            }
        }
        g.color = line
        g.stroke = BasicStroke(1f)
        g.draw(shape)
    }

    private fun toggle(g: Graphics2D, s: ProgressWidgetState, ui: ProgressWidgetUi, x: Double, y: Double, size: Double = 10.0) = icons.button(
        g, ui, ProgressWidgetAction.ToggleAll, x, y,
        if (s.isPaused) ProgressWidgetIcon.Resume else ProgressWidgetIcon.Pause,
        if (s.isPaused) "Resume" else "Pause", size = size,
    )

    private fun expand(g: Graphics2D, ui: ProgressWidgetUi, x: Double, y: Double, turn: Double = 0.0) = icons.button(
        g, ui, ProgressWidgetAction.Expand, x, y, ProgressWidgetIcon.Expand,
        if (ui.isExpanded) "Hide downloads" else "Show downloads", turn = turn,
    )

    /** the bar, and the top of the opened card of every template */
    private fun header(g: Graphics2D, s: ProgressWidgetState, ui: ProgressWidgetUi, w: Double, turn: Double) {
        val hasButtons = s.items.isNotEmpty() // not for the result of a finished download
        bar(g, s, if (hasButtons) w - BUTTONS + 14 else w)
        if (!hasButtons) return
        toggle(g, s, ui, w - 42, ProgressWidgetUi.HEADER_HEIGHT / 2.0)
        expand(g, ui, w - 19, ProgressWidgetUi.HEADER_HEIGHT / 2.0, turn)
    }

    private fun template(
        g: Graphics2D, template: ProgressWidgetTemplate, state: ProgressWidgetState,
        gaugeSpeed: Double, gaugeMax: Double, ui: ProgressWidgetUi,
    ) {
        val w = template.width.toDouble()
        val h = template.height.toDouble()
        val hasButtons = state.items.isNotEmpty()
        when (template) {
            ProgressWidgetTemplate.Bar -> header(g, state, ui, w, 0.0)
            ProgressWidgetTemplate.Pill -> {
                pill(g, state, w, h)
                if (!hasButtons) return
                toggle(g, state, ui, 19.0, h / 2, 7.0)
                expand(g, ui, w - 18, h / 2)
            }

            ProgressWidgetTemplate.Ring -> {
                ring(g, state, w, h)
                if (!hasButtons) return
                toggle(g, state, ui, w / 2 - 11, 78.0, 9.0)
                expand(g, ui, w / 2 + 11, 78.0)
            }

            ProgressWidgetTemplate.Speedometer -> {
                speedometer(g, state, w, gaugeSpeed, gaugeMax)
                if (!hasButtons) return
                toggle(g, state, ui, 20.0, h - 17)
                expand(g, ui, w - 20, h - 17)
            }

            ProgressWidgetTemplate.Graph -> {
                graph(g, state, w, h)
                if (!hasButtons) return
                toggle(g, state, ui, w - 42, 18.0)
                expand(g, ui, w - 19, 18.0)
            }
        }
    }

    private fun bar(g: Graphics2D, s: ProgressWidgetState, w: Double) {
        val left = 14.0
        val right = w - 14
        val percentWidth = textRight(g, s.percentText, right, 22.0, bold(12f), if (s.percent == 100) success else text)
        textLeft(g, s.title, left, 22.0, bold(12f), text, right - left - percentWidth - 10)
        progress(g, s.percent, left, 31.0, right - left, 4.0)
        val details = listOfNotNull(s.message, s.sizeText.takeIf { s.message == null || s.isPaused }, s.timeLeft).joinToString("  ·  ")
        val speedWidth = if (s.message == null) textRight(g, s.speedText, right, 51.0, bold(11f), text) else 0.0
        textLeft(g, details, left, 51.0, plain(11f), muted, right - left - speedWidth - 8)
    }

    private fun pill(g: Graphics2D, s: ProgressWidgetState, w: Double, h: Double) {
        val size = h - 14
        circle(g, s, 8.0, 7.0, size, 2.5f)
        val x = 8 + size + 9
        val right = if (s.items.isEmpty()) w - 14 else w - 34
        if (s.message != null) {
            textLeft(g, s.message, x, 22.5, bold(12f), text, right - x)
            return
        }
        val speed = textRight(g, s.speedText, right, 22.5, plain(11.5f), muted)
        textLeft(g, s.percentText, x, 22.5, bold(12f), text, right - speed - x)
    }

    private fun ring(g: Graphics2D, s: ProgressWidgetState, w: Double, h: Double) {
        circle(g, s, 8.0, 8.0, w - 16, 4f)
        if (s.message != null) {
            textCenter(g, s.message, w / 2, if (s.items.isEmpty()) h / 2 + 4 else 60.0, if (s.items.isEmpty()) bold(11f) else plain(10f), text, w - 28)
            if (s.items.isNotEmpty()) textCenter(g, s.percentText, w / 2, 45.0, bold(17f), text, w - 26)
            return
        }
        textCenter(g, s.percentText, w / 2, 45.0, bold(17f), text, w - 26)
        textCenter(g, s.speedText, w / 2, 60.0, plain(10f), muted, w - 26)
    }

    private fun speedometer(g: Graphics2D, s: ProgressWidgetState, w: Double, speed: Double, max: Double) {
        val cx = w / 2
        val cy = 78.0
        val r = 58.0
        // a little more than a half circle, open at the bottom
        val start = 190.0
        val sweep = 200.0
        val fraction = (speed / max).coerceIn(0.0, 1.0)
        g.stroke = BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = line
        g.draw(Arc2D.Double(cx - r, cy - r, r * 2, r * 2, start, -sweep, Arc2D.OPEN))
        if (fraction > 0.005) {
            g.color = accent
            g.draw(Arc2D.Double(cx - r, cy - r, r * 2, r * 2, start, -sweep * fraction, Arc2D.OPEN))
        }

        fun ray(angle: Double, from: Double, to: Double) =
            Line2D.Double(cx + cos(angle) * from, cy - sin(angle) * from, cx + cos(angle) * to, cy - sin(angle) * to)

        g.stroke = BasicStroke(1f)
        g.color = text.alpha(0.3f)
        for (i in 0..4) g.draw(ray((start - sweep * i / 4) * PI / 180, r - 8, r - 11))
        g.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = text
        // the needle starts away from the centre so that it doesn't cross the number
        g.draw(ray((start - sweep * fraction) * PI / 180, 30.0, r - 12))
        if (s.message != null) {
            textCenter(g, s.message, cx, cy + 6, bold(12f), text, 84.0)
        } else {
            textCenter(g, s.speedText.substringBefore(' '), cx, cy + 5, bold(17f), text, 60.0)
            textCenter(g, s.speedText.substringAfter(' ', ""), cx, cy + 18, plain(9.5f), muted, 60.0)
        }
        val bottom = listOfNotNull(s.percentText, s.timeLeft).joinToString("  ·  ")
        textCenter(g, bottom, cx, 113.0, plain(10.5f), muted, w - 64)
    }

    private fun graph(g: Graphics2D, s: ProgressWidgetState, w: Double, h: Double) {
        val left = 14.0
        val right = w - 14
        val topRight = if (s.items.isEmpty()) right else w - BUTTONS
        val speedWidth = textRight(g, s.message ?: s.speedText, topRight, 22.0, bold(12f), text)
        textLeft(g, s.title, left, 22.0, plain(11.5f), muted, topRight - left - speedWidth - 10)
        val top = 32.0
        val bottom = h - 28
        val max = (s.history.maxOrNull() ?: 0L).coerceAtLeast(1L) * 1.1
        g.color = line
        g.stroke = BasicStroke(1f)
        g.draw(Line2D.Double(left, bottom, right, bottom))
        if (s.history.size > 1) {
            val step = (right - left) / (HISTORY_SECONDS - 1)
            val firstX = right - step * (s.history.size - 1)
            val curve = Path2D.Double()
            s.history.forEachIndexed { i, value ->
                val x = firstX + step * i
                val y = bottom - (bottom - top) * (value / max)
                if (i == 0) curve.moveTo(x, y) else curve.lineTo(x, y)
            }
            val area = Path2D.Double(curve)
            area.lineTo(right, bottom)
            area.lineTo(firstX, bottom)
            area.closePath()
            g.color = accent.alpha(0.14f)
            g.fill(area)
            g.color = accent
            g.stroke = BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(curve)
        }
        val percent = textRight(g, s.percentText, right, h - 11, bold(11f), accentOf(s))
        textLeft(
            g, listOfNotNull(s.sizeText, s.timeLeft).joinToString("  ·  "),
            left, h - 11, plain(11f), muted, right - left - percent - 8,
        )
    }

    /** the downloads under the header, [height] is what is visible of them */
    private fun list(g: Graphics2D, s: ProgressWidgetState, ui: ProgressWidgetUi, w: Double, height: Double) {
        if (height < 1 || s.items.isEmpty()) return
        val top = ProgressWidgetUi.HEADER_HEIGHT.toDouble()
        g.color = line
        g.stroke = BasicStroke(1f)
        g.draw(Line2D.Double(0.0, top, w, top))
        val viewport = Rectangle2D.Double(0.0, top + 1, w, height - 2)
        g.clip(viewport)
        ui.viewport = viewport
        var y = top + 4 - ui.scroll
        s.items.forEachIndexed { index, item ->
            val rowHeight = ui.rowHeight(s, item)
            if (y + rowHeight > top && y < top + height) row(g, s, item, ui, y, w, isFirst = index == 0)
            y += rowHeight
        }
        ui.viewport = null
        val content = ui.contentHeight(s)
        if (content > height + 1 && ui.isExpanded && height >= ProgressWidgetUi.MIN_LIST_HEIGHT_FOR_SCROLLBAR) {
            val thumb = (height * height / content).coerceAtLeast(24.0)
            val thumbY = top + 3 + (height - 6 - thumb) * (ui.scroll / (content - height)).coerceIn(0.0, 1.0)
            g.color = text.alpha(0.2f)
            g.fill(RoundRectangle2D.Double(w - 6, thumbY, 3.0, thumb, 3.0, 3.0))
        }
    }

    private fun row(g: Graphics2D, s: ProgressWidgetState, item: ProgressWidgetItem, ui: ProgressWidgetUi, y: Double, w: Double, isFirst: Boolean) {
        val left = 14.0
        val right = w - 14
        if (!isFirst) {
            g.color = line
            g.stroke = BasicStroke(1f)
            g.draw(Line2D.Double(left, y, right, y))
        }
        val several = s.items.size > 1
        val open = ui.isOpen(s, item)
        val middle = if (several) y + 16 else y + ProgressWidgetUi.SINGLE_ROW / 2
        var x = w - 19
        fun button(
            kind: ProgressWidgetAction.Kind, icon: ProgressWidgetIcon, tip: String,
            enabled: Boolean = true, isOn: Boolean = false, turn: Double = 0.0,
        ) {
            icons.button(g, ui, ProgressWidgetAction.Item(item.id, kind), x, middle, icon, tip, 9.5, enabled, isOn, turn)
            x -= 22
        }
        if (several) {
            button(
                ProgressWidgetAction.Kind.Details, ProgressWidgetIcon.Expand,
                if (open) "Hide details" else "Show details", turn = if (open) 1.0 else 0.0,
            )
        }
        button(ProgressWidgetAction.Kind.Remove, ProgressWidgetIcon.Cancel, "Cancel: remove it and its partial file")
        button(
            ProgressWidgetAction.Kind.Reconnect, ProgressWidgetIcon.Refresh,
            if (item.canContinueLater) "Reconnect: new connections, keeps what is downloaded" else "This server can't continue a download",
            enabled = item.canContinueLater,
        )
        if (item.isActive) button(ProgressWidgetAction.Kind.Toggle, ProgressWidgetIcon.Pause, "Pause")
        else button(ProgressWidgetAction.Kind.Toggle, ProgressWidgetIcon.Resume, "Resume")
        button(
            ProgressWidgetAction.Kind.First, ProgressWidgetIcon.First,
            if (item.isBoosted) "Has priority. Click to take it away" else "Download First",
            isOn = item.isBoosted,
        )

        val warning = when ((ui.armed as? ProgressWidgetAction.Item)?.takeIf { it.id == item.id }?.kind) {
            ProgressWidgetAction.Kind.Remove -> "Click ✕ again to delete it"
            ProgressWidgetAction.Kind.Toggle -> "Can't be resumed. Click again to stop"
            else -> null
        }
        var textX = left
        if (item.priority > 0) textX += badge(g, item, left, middle) + 7
        val textWidth = x + 8 - textX
        val summaryColor = if (warning != null) icons.danger else muted
        if (several) {
            textLeft(g, item.name, textX, y + 20, bold(11.5f), text, textWidth)
            val summary = warning ?: listOfNotNull(item.percent?.let { "$it%" }, item.summary).joinToString("  ·  ")
            textLeft(g, summary, left, y + 36, plain(10.5f), summaryColor, right - left)
            progress(g, item.percent, left, y + 42, right - left, 2.5)
        } else {
            textLeft(g, warning ?: item.summary, textX, middle + 4, plain(11f), summaryColor, textWidth)
        }
        if (!open) return
        item.details.forEachIndexed { i, (label, value) ->
            val lineY = y + ui.rowTop(s) + 12 + i * ProgressWidgetUi.DETAIL
            textLeft(g, label, left, lineY, plain(10.5f), muted, 84.0)
            textLeft(g, value, left + 90, lineY, plain(10.5f), text, right - left - 90)
        }
    }

    /** the place in the priority list; returns its width */
    private fun badge(g: Graphics2D, item: ProgressWidgetItem, x: Double, middle: Double): Double {
        val label = "${item.priority}"
        g.font = bold(10f)
        val width = maxOf(15.0, widthOf(g, label) + 8)
        g.color = if (item.isBoosted) accent else text.alpha(0.14f)
        g.fill(RoundRectangle2D.Double(x, middle - 7.5, width, 15.0, 7.0, 7.0))
        textCenter(g, label, x + width / 2, middle + 3.7, bold(10f), if (item.isBoosted) onAccent else text, width)
        return width
    }

    private fun accentOf(s: ProgressWidgetState) = if (s.percent == 100) success else accent

    private fun progress(g: Graphics2D, percent: Int?, x: Double, y: Double, w: Double, h: Double) {
        g.color = line
        g.fill(RoundRectangle2D.Double(x, y, w, h, h, h))
        val part = (percent ?: 0) / 100.0 * w
        if (part <= 0) return
        g.color = if (percent == 100) success else accent
        g.fill(RoundRectangle2D.Double(x, y, part.coerceAtLeast(h), h, h, h))
    }

    private fun circle(g: Graphics2D, s: ProgressWidgetState, x: Double, y: Double, size: Double, thickness: Float) {
        g.stroke = BasicStroke(thickness, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = line
        g.draw(Ellipse2D.Double(x, y, size, size))
        val percent = s.percent ?: 0
        if (percent <= 0) return
        g.color = accentOf(s)
        g.draw(Arc2D.Double(x, y, size, size, 90.0, -3.6 * percent, Arc2D.OPEN))
    }

    private fun textLeft(g: Graphics2D, value: String, x: Double, y: Double, font: Font, color: Color, maxWidth: Double) {
        g.font = font
        g.color = color
        g.drawString(ellipsis(g, value, maxWidth), x.toFloat(), y.toFloat())
    }

    /** returns the width of the text */
    private fun textRight(g: Graphics2D, value: String, right: Double, y: Double, font: Font, color: Color): Double {
        g.font = font
        g.color = color
        val width = widthOf(g, value)
        g.drawString(value, (right - width).toFloat(), y.toFloat())
        return width
    }

    private fun textCenter(g: Graphics2D, value: String, cx: Double, y: Double, font: Font, color: Color, maxWidth: Double) {
        g.font = font
        g.color = color
        val shown = ellipsis(g, value, maxWidth)
        g.drawString(shown, (cx - widthOf(g, shown) / 2).toFloat(), y.toFloat())
    }

    private fun widthOf(g: Graphics2D, value: String) = g.fontMetrics.getStringBounds(value, g).width

    private fun ellipsis(g: Graphics2D, value: String, maxWidth: Double): String {
        if (widthOf(g, value) <= maxWidth) return value
        var end = value.length
        while (end > 0 && widthOf(g, value.substring(0, end) + "…") > maxWidth) end--
        return value.substring(0, end) + "…"
    }

    companion object {
        const val HISTORY_SECONDS = 60

        /** room for the two buttons on the right */
        private const val BUTTONS = 58.0
        private const val CARD_ARC = 22.0

        private val fonts = HashMap<Pair<Float, Boolean>, Font>()

        // from StyleContext: unlike Font(...) it falls back to other fonts, e.g. for Hindi file names
        private fun font(size: Float, bold: Boolean) = fonts.getOrPut(size to bold) {
            StyleContext.getDefaultStyleContext()
                .getFont(if (bold) "Segoe UI Semibold" else "Segoe UI", Font.PLAIN, 12)
                .deriveFont(size)
        }

        private fun plain(size: Float) = font(size, false)
        private fun bold(size: Float) = font(size, true)
        private fun Color.alpha(value: Float) = Color(red, green, blue, (value * 255).toInt())

        /** the end of the speedometer's scale for the fastest speed seen: 100 KB/s, 250, 500, 1000, 2500… */
        fun gaugeMaxFor(fastest: Long): Double {
            val steps = doubleArrayOf(2.5, 2.0, 2.0)
            var scale = 100.0 * 1024
            var i = 0
            while (scale < fastest) scale *= steps[i++ % steps.size]
            return scale
        }
    }
}
