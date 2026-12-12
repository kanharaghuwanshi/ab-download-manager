package com.abdownloadmanager.desktop.progresswidget

import com.abdownloadmanager.shared.util.ui.MyColors
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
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
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener
import kotlin.math.abs

/** what the user can do with the widget */
internal interface ProgressWidgetActions {
    fun open()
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

    private val canvas = object : JComponent() {
        override fun paintComponent(g: Graphics) {
            val state = state ?: return
            painter?.paint(g as Graphics2D, template, state, gaugeSpeed, gaugeMax)
        }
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

    init {
        val mouse = object : MouseAdapter() {
            private var grabbedAt: Point? = null
            override fun mousePressed(e: MouseEvent) {
                if (e.isPopupTrigger) return showMenu(e)
                if (SwingUtilities.isLeftMouseButton(e)) grabbedAt = e.point
            }

            override fun mouseDragged(e: MouseEvent) {
                val start = grabbedAt ?: return
                if (!isDragging && start.distance(e.point) < 4) return
                isDragging = true
                window.setLocation(e.xOnScreen - start.x, e.yOnScreen - start.y)
            }

            override fun mouseReleased(e: MouseEvent) {
                if (e.isPopupTrigger) return showMenu(e)
                if (isDragging) {
                    placeAt(window.location)
                    actions.moved(ProgressWidgetOptions.Position(window.x, window.y))
                }
                grabbedAt = null
                isDragging = false
            }

            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 2) actions.open()
            }
        }
        canvas.addMouseListener(mouse)
        canvas.addMouseMotionListener(mouse)
    }

    fun setLook(options: ProgressWidgetOptions, colors: MyColors) {
        painter = ProgressWidgetPainter(colors)
        template = options.template
        window.size = Dimension(template.width, template.height)
        if (!isDragging) placeAt(options.position?.let { Point(it.x, it.y) })
        window.opacity = (options.opacityPercent / 100f).coerceIn(0.3f, 1f)
        canvas.repaint()
    }

    fun show(newState: ProgressWidgetState, visible: Boolean) {
        state = newState
        if (newState.speed > gaugeMax) gaugeMax = ProgressWidgetPainter.gaugeMaxFor(newState.speed)
        if (window.isVisible != visible) window.isVisible = visible
        if (!visible) return
        if (template == ProgressWidgetTemplate.Speedometer) needle.start() else gaugeSpeed = newState.speed.toDouble()
        canvas.repaint()
    }

    fun dispose() {
        needle.stop()
        window.dispose()
    }

    /** null = bottom right of the main screen; anything else is kept inside the screen it is on */
    private fun placeAt(wanted: Point?) {
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val screenOfWanted = wanted?.let { point ->
            val area = Rectangle(point, window.size)
            environment.screenDevices.map { it.defaultConfiguration to it.defaultConfiguration.bounds.intersection(area) }
                .filter { (_, shared) -> !shared.isEmpty }
                .maxByOrNull { (_, shared) -> shared.width * shared.height }?.first
        }
        val screen = screenOfWanted ?: environment.defaultScreenDevice.defaultConfiguration
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(screen)
        val bounds = screen.bounds
        val left = bounds.x + insets.left
        val top = bounds.y + insets.top
        val right = bounds.x + bounds.width - insets.right - window.width
        val bottom = bounds.y + bounds.height - insets.bottom - window.height
        // also when the saved screen was unplugged: back to the corner
        val target = wanted.takeIf { screenOfWanted != null } ?: Point(right - 16, bottom - 16)
        window.setLocation(target.x.coerceIn(left, maxOf(left, right)), target.y.coerceIn(top, maxOf(top, bottom)))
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
        const val NAME = "MyIDM progress"
    }
}
