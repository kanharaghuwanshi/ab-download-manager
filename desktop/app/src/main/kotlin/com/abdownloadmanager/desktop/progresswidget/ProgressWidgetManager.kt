package com.abdownloadmanager.desktop.progresswidget

import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import com.abdownloadmanager.shared.util.convertPositiveSizeToHumanReadable
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * MyIDM (D-043): shows [ProgressWidgetWindow] while something downloads. Nothing runs and no window exists when nothing
 * downloads or the widget is off; while it is shown it is drawn once per second.
 */
class ProgressWidgetManager(
    private val scope: CoroutineScope,
    private val options: ProgressWidgetOptionsStorage,
    private val downloadSystem: DownloadSystem,
    private val themeManager: ThemeManager,
    private val units: SizeAndSpeedUnitProvider,
) {
    private val monitor = downloadSystem.downloadMonitor
    private val hiddenForNow = MutableStateFlow(false)
    private val previewRequest = MutableStateFlow(0)

    // the fields below are only used on the event thread (Dispatchers.Main)
    private var window: ProgressWidgetWindow? = null
    private var lastIds: Set<Long> = emptySet()
    private var lastState: ProgressWidgetState? = null
    private var handledPreview = 0

    private data class Mode(val enabled: Boolean, val downloading: Boolean, val previewRequest: Int)

    private var booted = false

    fun boot(appComponent: AppComponent) {
        if (booted) return
        booted = true
        val actions = actions(appComponent)
        val downloading = monitor.activeDownloadCount.map { it > 0 }.distinctUntilChanged()
        scope.launch(Dispatchers.Main) {
            combine(options.enabled, downloading, hiddenForNow, previewRequest) { enabled, active, hidden, preview ->
                Mode(enabled = enabled && !(active && hidden), downloading = active, previewRequest = preview)
            }.distinctUntilChanged().collectLatest { mode ->
                if (!mode.downloading) hiddenForNow.value = false
                when {
                    !mode.enabled -> close()
                    mode.downloading -> showDownloads(actions)
                    lastIds.isNotEmpty() -> showResult()
                    mode.previewRequest > handledPreview -> showPreview(mode.previewRequest, actions)
                    else -> close()
                }
            }
        }
        // a new look is applied at once
        combine(options.data, themeManager.currentThemeColor) { options, colors -> options to colors }
            .onEach { (options, colors) -> scope.launch(Dispatchers.Main) { window?.setLook(options, colors) } }
            .launchIn(scope)
        // changed in the settings while nothing downloads: show what it looks like
        combine(options.template, options.opacityPercent, options.enabled) { template, opacity, enabled ->
            Triple(template, opacity, enabled)
        }.distinctUntilChanged().drop(1)
            .onEach { previewRequest.value++ }
            .launchIn(scope)
    }

    private fun actions(appComponent: AppComponent) = object : ProgressWidgetActions {
        override fun open() = appComponent.openHome()
        override fun pauseAll() {
            scope.launch { downloadSystem.stopAnything() }
        }

        override fun selectTemplate(template: ProgressWidgetTemplate) {
            options.template.value = template
        }

        override fun moved(position: ProgressWidgetOptions.Position) {
            options.position.value = position
        }

        override fun hideForNow() {
            if (monitor.activeDownloadCount.value > 0) hiddenForNow.value = true else close()
        }

        override fun turnOff() {
            options.enabled.value = false
        }
    }

    private fun openWindow(actions: ProgressWidgetActions): ProgressWidgetWindow =
        window ?: ProgressWidgetWindow(actions).also {
            it.setLook(options.data.value, themeManager.currentThemeColor.value)
            window = it
        }

    private fun close() {
        handledPreview = previewRequest.value
        window?.dispose()
        window = null
        lastIds = emptySet()
        lastState = null
    }

    private suspend fun showDownloads(actions: ProgressWidgetActions) = coroutineScope {
        handledPreview = previewRequest.value
        // the monitor only measures while somebody collects this flow, e.g. the main window, which may be closed
        launch(Dispatchers.Default) { monitor.activeDownloadListFlow.collect {} }
        val history = ArrayDeque(lastState?.history.orEmpty())
        while (true) {
            val active = monitor.activeDownloadListFlow.value.filter { it.status is DownloadJobStatus.IsActive }
            if (active.isEmpty()) {
                // not measured yet
                delay(200)
                continue
            }
            history.addLast(active.sumOf { it.speed.coerceAtLeast(0) })
            if (history.size > ProgressWidgetPainter.HISTORY_SECONDS) history.removeFirst()
            val state = stateOf(active, history.toList())
            lastIds = active.mapTo(HashSet()) { it.id }
            lastState = state
            openWindow(actions).show(state, visible = !FullScreen.isActive())
            delay(1.seconds)
        }
    }

    /** "Completed" or "Paused" for a moment, then the widget goes away */
    private suspend fun showResult() {
        val state = lastState
        val items = lastIds.mapNotNull { downloadSystem.getDownloadItemById(it) }
        val message = when {
            items.isEmpty() -> null // removed by the user
            items.all { it.status == DownloadStatus.Completed } -> "Completed"
            items.any { it.status == DownloadStatus.Error } -> "Failed"
            else -> "Paused"
        }
        if (state != null && message != null) {
            window?.show(
                state.copy(
                    percent = if (message == "Completed") 100 else state.percent,
                    speed = 0,
                    timeLeft = null,
                    message = message,
                ),
                visible = !FullScreen.isActive(),
            )
            delay(4.seconds)
        }
        close()
    }

    private suspend fun showPreview(request: Int, actions: ProgressWidgetActions) {
        handledPreview = request
        val speeds = listOf(31, 38, 35, 44, 52, 47, 55, 61, 58, 66, 63, 70, 64, 72, 78, 74, 69, 75, 82, 77)
            .map { it * 100_000L }
        openWindow(actions).show(
            ProgressWidgetState(
                title = "Preview: my-file.zip",
                percent = 64,
                speed = speeds.last(),
                speedText = speedText(speeds.last()),
                sizeText = sizeText(640L shl 20, 1000L shl 20),
                timeLeft = timeText(48),
                history = speeds,
            ),
            visible = true,
        )
        delay(6.seconds)
        close()
    }

    private fun stateOf(active: List<ProcessingDownloadItemState>, history: List<Long>): ProgressWidgetState {
        val speed = history.last()
        val single = active.singleOrNull()
        val sizesKnown = active.all { it.contentLength > 0 }
        val done = active.sumOf { it.progress }
        val total = active.sumOf { it.contentLength }
        val percents = active.mapNotNull { it.percent }
        return ProgressWidgetState(
            title = single?.name ?: "${active.size} downloads",
            percent = when {
                single != null -> single.percent
                sizesKnown -> (done * 100 / total).toInt()
                percents.size == active.size -> percents.average().toInt()
                else -> null
            }?.coerceIn(0, 100),
            speed = speed,
            speedText = speedText(speed),
            sizeText = sizeText(done, total.takeIf { sizesKnown }),
            timeLeft = when {
                single != null -> single.remainingTime
                sizesKnown && speed > 0 -> (total - done) / speed
                else -> null
            }?.let(::timeText),
            message = if (active.all { it.status is DownloadJobStatus.Retrying }) "Retrying…" else null,
            history = history,
        )
    }

    private fun speedText(speed: Long) = convertPositiveSpeedToHumanReadable(speed.coerceAtLeast(0), units.speedUnit.value)

    private fun sizeText(done: Long, total: Long?): String {
        fun text(size: Long) = convertPositiveSizeToHumanReadable(size, units.sizeUnit.value).getString()
        return if (total == null) text(done) else "${text(done)} / ${text(total)}"
    }

    private fun timeText(seconds: Long): String = when {
        seconds >= 24 * 3600 -> "${seconds / 86400}d ${seconds % 86400 / 3600}h"
        seconds >= 3600 -> "${seconds / 3600}h ${seconds % 3600 / 60}m"
        seconds >= 60 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds}s"
    }
}

/** a full screen video, game or presentation is in front: the widget would lie on top of it */
private object FullScreen {
    @Suppress("FunctionName")
    private interface Shell32 : Library {
        fun SHQueryUserNotificationState(state: IntByReference): Int
    }

    private val shell by lazy {
        if (Platform.isWindows()) runCatching { Native.load("shell32", Shell32::class.java) }.getOrNull() else null
    }

    fun isActive(): Boolean {
        val state = IntByReference()
        val result = runCatching { shell?.SHQueryUserNotificationState(state) }.getOrNull() ?: return false
        // QUNS_BUSY (a full screen app), QUNS_RUNNING_D3D_FULL_SCREEN, QUNS_PRESENTATION_MODE
        return result == 0 && state.value in 2..4
    }
}
