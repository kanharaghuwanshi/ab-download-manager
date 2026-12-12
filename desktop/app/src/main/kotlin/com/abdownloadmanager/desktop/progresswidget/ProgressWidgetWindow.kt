package com.abdownloadmanager.desktop.progresswidget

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

    /** where the widget itself is on the screen; the opened list is added under or over it */
    private var header = Rectangle(0, 0, template.width, template.height)
    private var panel: Rectangle? = null

    private val canvas = object : JComponent() {
        override fun paintComponent(g: Graphics) {
            val state = state ?: return
            val painter = painter ?: return
            controls.areas.clear()
            paintPart(g, header) { painter.paint(it, template, state, gaugeSpeed, gaugeMax, controls) }
            panel?.let { area ->
                paintPart(g, area) { painter.paintPanel(it, state, controls, area.width.toDouble(), area.height.toDouble()) }
            }
        }

        override fun getToolTipText(e: MouseEvent): String? = controls.areaAt(e.x, e.y)?.tip
    }

    private fun paintPart(g: Graphics, area: Rectangle, paint: (Graphics2D) -> Unit) {
        val part = g.create() as Graphics2D
        controls.originX = area.x - window.x
        controls.originY = area.y - window.y
        part.translate(controls.originX, controls.originY)
        paint(part)
        part.dispose()
    }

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
                panel?.translate(dx, dy)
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
                if (panel?.contains(window.x + e.x, window.y + e.y) != true) return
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

    /** the widget stays where it is; the list opens where there is room for it */
    private fun layout() {
        val state = state
        panel = if (state != null && controls.isExpanded && state.items.isNotEmpty()) {
            val area = screenOf(header)?.let(::usableArea) ?: Rectangle(header)
            val below = area.y + area.height - (header.y + header.height) - GAP
            val above = header.y - area.y - GAP
            val content = controls.contentHeight(state).toInt()
            val wanted = minOf(content, ProgressWidgetUi.MAX_PANEL_HEIGHT)
            val isAbove = below < wanted && above > below
            val height = minOf(wanted, maxOf(if (isAbove) above else below, 80))
            controls.scroll = controls.scroll.coerceIn(0.0, maxOf(0, content - height).toDouble())
            val width = maxOf(ProgressWidgetUi.PANEL_WIDTH, header.width)
            Rectangle(
                header.x.coerceIn(minOf(area.x, header.x), maxOf(area.x, area.x + area.width - width))
                    // under a widget at the right edge of the screen both end at the same line
                    .let { if (header.x + width > area.x + area.width) header.x + header.width - width else it },
                if (isAbove) header.y - GAP - height else header.y + header.height + GAP,
                width, height,
            )
        } else null
        val bounds = panel?.union(header) ?: Rectangle(header)
        if (window.bounds != bounds) window.bounds = bounds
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
        private const val GAP = 6
        const val NAME = "MyIDM progress"
    }
}
