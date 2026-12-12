package com.abdownloadmanager.desktop.progresswidget

import java.awt.geom.Rectangle2D
import javax.swing.border.LineBorder
import javax.swing.border.EmptyBorder
import javax.swing.border.CompoundBorder
import javax.swing.plaf.BorderUIResource
import javax.swing.plaf.ColorUIResource
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.abdownloadmanager.shared.util.ui.MyColors
import java.awt.Color
import java.awt.Cursor
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.JRadioButtonMenuItem
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.ToolTipManager
import javax.swing.UIManager
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener
import kotlin.math.abs

/** what the user can do with the widget */
internal interface ProgressWidgetActions {
    fun open()
    fun pause(ids: List<Long>)
    fun resume(ids: List<Long>)

    /** stop and go on with new connections */
    fun reconnect(id: Long)

    fun setFirst(id: Long, first: Boolean)

    /** with its partial file */
    fun remove(id: Long)
    fun pauseAll()
    fun selectTemplate(template: ProgressWidgetTemplate)
    fun moved(position: ProgressWidgetOptions.Position)
    fun hideForNow()
    fun turnOff()
}

/**
 * MyIDM (D-043): a small always-on-top window that doesn't take the focus (except for its menu). Use it on the AWT event
 * thread only. It is created for a download and disposed afterwards.
 */
internal class ProgressWidgetWindow(
    private val actions: ProgressWidgetActions,
) {
    private var template = ProgressWidgetTemplate.Bar
    private var painter: ProgressWidgetPainter? = null
    private var state: ProgressWidgetState? = null
    private var gaugeSpeed = 0.0
    private var gaugeMax = ProgressWidgetPainter.gaugeMaxFor(0)

    private val controls = ProgressWidgetUi()

    /** where the closed widget is on the screen */
    private var header = Rectangle(0, 0, template.width, template.height)

    /**
     * What the opened card may cover. The window always has this size (what isn't drawn is transparent and lets clicks through),
     * so opening only draws: a window that changes its place and size while it grows upwards flickers.
     */
    private var room = Rectangle(header)
    private var growsUp = false

    /** 0 = closed, 1 = open */
    private var openness = 0.0
    private var listHeight = 0.0

    private val canvas = object : JComponent() {
        override fun paintComponent(g: Graphics) {
            val state = state ?: return
            val painter = painter ?: return
            controls.areas.clear()
            painter.paint(g as Graphics2D, template, state, gaugeSpeed, gaugeMax, controls, place())
        }

        override fun getToolTipText(e: MouseEvent): String? = controls.areaAt(e.x, e.y)?.tip
    }

    private fun place(): ProgressWidgetPainter.Place {
        val closed = Rectangle(header).apply { translate(-room.x, -room.y) }
        val height = ProgressWidgetUi.HEADER_HEIGHT + listHeight
        val open = Rectangle2D.Double(0.0, if (growsUp) closed.y + closed.height - height else closed.y.toDouble(), cardWidth().toDouble(), height)
        // starts fast, ends slowly
        val eased = 1 - (1 - openness) * (1 - openness) * (1 - openness)
        return ProgressWidgetPainter.Place(closed, open, eased)
    }

    private fun cardWidth() = maxOf(ProgressWidgetUi.CARD_WIDTH, header.width)

    private val window = JFrame(NAME).apply {
        isUndecorated = true
        type = java.awt.Window.Type.UTILITY // no taskbar button
        isAlwaysOnTop = true
        focusableWindowState = false
        background = Color(0, 0, 0, 0)
        defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE
        contentPane = canvas
    }

    // moves the needle to the new speed in about 0.3 s; runs only for the speedometer and only while the needle moves
    private val needle = Timer(30) { moveNeedle() }

    private fun moveNeedle() {
        val target = (state?.speed ?: 0L).toDouble()
        gaugeSpeed += (target - gaugeSpeed) * 0.3
        if (abs(target - gaugeSpeed) < gaugeMax / 400) {
            gaugeSpeed = target
            needle.stop()
        }
        canvas.repaint()
    }

    // opens, closes and resizes the card in about 0.16 s; runs only while something moves
    private var lastFrame = 0L
    private val motion = Timer(12) { moveCard() }

    private fun isOpen() = controls.isExpanded && !state?.items.isNullOrEmpty()

    private fun wantedListHeight(): Double {
        val state = state?.takeIf { it.items.isNotEmpty() } ?: return listHeight
        return minOf(controls.contentHeight(state), (room.height - ProgressWidgetUi.HEADER_HEIGHT).toDouble())
    }

    private fun moveCard() {
        val now = System.nanoTime()
        val seconds = ((now - lastFrame) / 1e9).coerceIn(0.0, 0.03)
        lastFrame = now
        val target = if (isOpen()) 1.0 else 0.0
        val step = seconds / OPEN_SECONDS
        openness = if (target > openness) minOf(target, openness + step) else maxOf(target, openness - step)
        val wanted = wantedListHeight()
        // the height of an open list follows what is in it; while it opens the card grows to it anyway
        listHeight = if (openness < 1 && target == 1.0 || abs(wanted - listHeight) < 0.6) wanted
        else listHeight + (wanted - listHeight) * minOf(1.0, seconds * 22)
        if (openness == target && listHeight == wanted) motion.stop()
        canvas.repaint()
    }

    private fun startMotion() {
        if (motion.isRunning) return
        lastFrame = System.nanoTime()
        motion.start()
    }

    private var isDragging = false

    // a click that needs a second one is forgotten after a while
    private val disarm = Timer(4000) {
        controls.armed = null
        canvas.repaint()
    }.apply { isRepeats = false }

    init {
        // the window never is the active one, tooltips would not be shown
        UIManager.put("ToolTipManager.enableToolTipMode", "allWindows")
        ToolTipManager.sharedInstance().registerComponent(canvas)
        val mouse = object : MouseAdapter() {
            private var grabbedAt: Point? = null
            private var pressed: ProgressWidgetAction? = null
            override fun mousePressed(e: MouseEvent) {
                if (e.isPopupTrigger) return showMenu(e)
                if (!SwingUtilities.isLeftMouseButton(e)) return
                pressed = controls.areaAt(e.x, e.y)?.action
                if (pressed == null) grabbedAt = e.point
            }

            override fun mouseDragged(e: MouseEvent) {
                val start = grabbedAt ?: return
                if (!isDragging && start.distance(e.point) < 4) return
                isDragging = true
                val dx = e.xOnScreen - start.x - window.x
                val dy = e.yOnScreen - start.y - window.y
                header.translate(dx, dy)
                room.translate(dx, dy)
                window.setLocation(window.x + dx, window.y + dy)
            }

            override fun mouseReleased(e: MouseEvent) {
                if (e.isPopupTrigger) return showMenu(e)
                if (isDragging) {
                    isDragging = false
                    placeHeader(header.location)
                    layout()
                    actions.moved(ProgressWidgetOptions.Position(header.x, header.y))
                }
                grabbedAt = null
                val action = pressed ?: return
                pressed = null
                if (controls.areaAt(e.x, e.y)?.action == action) clicked(action)
            }

            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 2 && controls.areaAt(e.x, e.y) == null) actions.open()
            }

            override fun mouseMoved(e: MouseEvent) = hover(controls.areaAt(e.x, e.y)?.action)
            override fun mouseExited(e: MouseEvent) = hover(null)

            override fun mouseWheelMoved(e: MouseWheelEvent) {
                if (openness < 1) return
                controls.scroll += e.preciseWheelRotation * 36
                layout()
            }
        }
        canvas.addMouseListener(mouse)
        canvas.addMouseMotionListener(mouse)
        canvas.addMouseWheelListener(mouse)
    }

    private fun hover(action: ProgressWidgetAction?) {
        if (controls.hovered == action) return
        controls.hovered = action
        canvas.cursor = Cursor.getPredefinedCursor(if (action == null) Cursor.DEFAULT_CURSOR else Cursor.HAND_CURSOR)
        canvas.repaint()
    }

    private fun clicked(action: ProgressWidgetAction) {
        val items = state?.items ?: return
        val wasArmed = controls.armed == action
        controls.armed = null
        when (action) {
            ProgressWidgetAction.Expand -> {
                controls.isExpanded = !controls.isExpanded
                controls.scroll = 0.0
            }

            ProgressWidgetAction.ToggleAll -> {
                val active = items.filter { it.isActive }
                val risky = active.firstOrNull { !it.canContinueLater }
                when {
                    active.isEmpty() -> actions.resume(items.map { it.id })
                    risky == null -> actions.pause(active.map { it.id })
                    else -> {
                        // the question is asked in the list, at the download that can't be resumed
                        controls.isExpanded = true
                        arm(ProgressWidgetAction.Item(risky.id, ProgressWidgetAction.Kind.Toggle))
                    }
                }
            }

            is ProgressWidgetAction.Item -> {
                val item = items.find { it.id == action.id } ?: return
                when (action.kind) {
                    ProgressWidgetAction.Kind.Details -> controls.openItem = item.id.takeIf { it != controls.openItem }
                    ProgressWidgetAction.Kind.First -> actions.setFirst(item.id, !item.isBoosted)
                    ProgressWidgetAction.Kind.Reconnect -> actions.reconnect(item.id)
                    ProgressWidgetAction.Kind.Remove -> if (wasArmed) actions.remove(item.id) else arm(action)
                    ProgressWidgetAction.Kind.Toggle -> when {
                        !item.isActive -> actions.resume(listOf(item.id))
                        item.canContinueLater || wasArmed -> actions.pause(listOf(item.id))
                        else -> arm(action)
                    }
                }
            }
        }
        layout()
    }

    private fun arm(action: ProgressWidgetAction) {
        controls.armed = action
        disarm.restart()
    }

    fun setLook(options: ProgressWidgetOptions, colors: MyColors) {
        painter = ProgressWidgetPainter(colors)
        UIManager.put("ToolTip.background", ColorUIResource(Color(colors.surface.toArgb())))
        UIManager.put("ToolTip.foreground", ColorUIResource(Color(colors.onSurface.toArgb())))
        val border = colors.onSurface.copy(alpha = 0.15f).compositeOver(colors.surface)
        UIManager.put("ToolTip.border", BorderUIResource(CompoundBorder(LineBorder(Color(border.toArgb())), EmptyBorder(3, 7, 3, 7))))
        template = options.template
        header.setSize(template.width, template.height)
        if (!isDragging) {
            placeHeader(options.position?.let { Point(it.x, it.y) })
            layout()
        }
        window.opacity = (options.opacityPercent / 100f).coerceIn(0.3f, 1f)
        canvas.repaint()
    }

    fun show(newState: ProgressWidgetState, visible: Boolean) {
        state = newState
        if (newState.speed > gaugeMax) gaugeMax = ProgressWidgetPainter.gaugeMaxFor(newState.speed)
        if (!isDragging) layout()
        if (window.isVisible != visible) window.isVisible = visible
        if (!visible) return
        if (template == ProgressWidgetTemplate.Speedometer) needle.start() else gaugeSpeed = newState.speed.toDouble()
        canvas.repaint()
    }

    fun dispose() {
        needle.stop()
        motion.stop()
        disarm.stop()
        ToolTipManager.sharedInstance().unregisterComponent(canvas)
        window.dispose()
    }

    /** the free part of the screen, without the taskbar */
    private fun usableArea(screen: GraphicsConfiguration): Rectangle {
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(screen)
        val bounds = screen.bounds
        return Rectangle(
            bounds.x + insets.left, bounds.y + insets.top,
            bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom,
        )
    }

    private fun screenOf(area: Rectangle): GraphicsConfiguration? =
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            .map { it.defaultConfiguration to it.defaultConfiguration.bounds.intersection(area) }
            .filter { (_, shared) -> !shared.isEmpty }
            .maxByOrNull { (_, shared) -> shared.width * shared.height }?.first

    /** null = bottom right of the main screen; anything else is kept inside the screen it is on */
    private fun placeHeader(wanted: Point?) {
        val screenOfWanted = wanted?.let { screenOf(Rectangle(it, header.size)) }
        val area = usableArea(
            screenOfWanted
                ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        )
        val right = area.x + area.width - header.width
        val bottom = area.y + area.height - header.height
        // also when the saved screen was unplugged: back to the corner
        val target = wanted.takeIf { screenOfWanted != null } ?: Point(right - 16, bottom - 16)
        header.setLocation(target.x.coerceIn(area.x, maxOf(area.x, right)), target.y.coerceIn(area.y, maxOf(area.y, bottom)))
    }

    /** the closed widget stays where it is; the card grows to where there is more room */
    private fun layout() {
        val area = screenOf(header)?.let(::usableArea) ?: Rectangle(header)
        val full = ProgressWidgetUi.HEADER_HEIGHT + ProgressWidgetUi.MAX_LIST_HEIGHT
        val below = area.y + area.height - header.y
        val above = header.y + header.height - area.y
        growsUp = below < full && above > below
        val height = minOf(full, maxOf(if (growsUp) above else below, ProgressWidgetUi.HEADER_HEIGHT + 80)).coerceAtLeast(header.height)
        val width = cardWidth()
        // at the right edge of the screen both end at the same line
        val x = if (header.x + width > area.x + area.width) header.x + header.width - width else header.x
        val wanted = Rectangle(x, if (growsUp) header.y + header.height - height else header.y, width, height)
        if (room != wanted || window.bounds != wanted) {
            room = wanted
            window.bounds = wanted
        }
        state?.let {
            val hidden = controls.contentHeight(it) - wantedListHeight()
            controls.scroll = controls.scroll.coerceIn(0.0, maxOf(0.0, hidden))
        }
        if (openness != (if (isOpen()) 1.0 else 0.0) || (isOpen() && listHeight != wantedListHeight())) {
            if (window.isVisible) startMotion() else {
                openness = if (isOpen()) 1.0 else 0.0
                listHeight = wantedListHeight()
            }
        }
        canvas.repaint()
    }

    private fun showMenu(e: MouseEvent) {
        val menu = JPopupMenu()
        fun item(text: String, action: () -> Unit) = JMenuItem(text).apply { addActionListener { action() } }
        menu.add(item("Open MyIDM") { actions.open() })
        menu.add(item("Pause all") { actions.pauseAll() })
        menu.addSeparator()
        menu.add(JMenu("Template").apply {
            for (option in ProgressWidgetTemplate.entries) {
                add(JRadioButtonMenuItem(option.title, option == template).apply {
                    addActionListener { actions.selectTemplate(option) }
                })
            }
        })
        menu.addSeparator()
        menu.add(item("Hide until the next download") { actions.hideForNow() })
        menu.add(item("Turn the widget off") { actions.turnOff() })

        // only a focused window notices a click in another app, which has to close the menu
        val focus = object : WindowFocusListener {
            override fun windowGainedFocus(e: WindowEvent) = Unit
            override fun windowLostFocus(e: WindowEvent) {
                if (e.oppositeWindow == null) menu.isVisible = false
            }
        }
        menu.addPopupMenuListener(object : PopupMenuListener {
            override fun popupMenuWillBecomeVisible(e: PopupMenuEvent) = Unit
            override fun popupMenuCanceled(e: PopupMenuEvent) = Unit
            override fun popupMenuWillBecomeInvisible(e: PopupMenuEvent) {
                window.removeWindowFocusListener(focus)
                window.focusableWindowState = false
            }
        })
        window.focusableWindowState = true
        window.toFront()
        window.requestFocus()
        window.addWindowFocusListener(focus)
        menu.show(e.component, e.x, e.y)
    }

    companion object {
        private const val OPEN_SECONDS = 0.18
        const val NAME = "MyIDM progress"
    }
}
