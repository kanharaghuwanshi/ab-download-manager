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
import ir.amirab.downloader.downloaditem.contexts.RemovedBy
import ir.amirab.downloader.downloaditem.contexts.User
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.part.PartDownloadStatus
import ir.amirab.downloader.priority.DownloadPriorityManager
import ir.amirab.downloader.utils.ExceptionUtils
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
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
    private val priority: DownloadPriorityManager,
) {
    private val monitor = downloadSystem.downloadMonitor
    private val hiddenForNow = MutableStateFlow(false)
    private val previewRequest = MutableStateFlow(0)

    // the fields below are only used on the event thread (Dispatchers.Main)
    private var window: ProgressWidgetWindow? = null
    private var lastIds: Set<Long> = emptySet()
    private var lastState: ProgressWidgetState? = null
    private var handledPreview = 0
    private val stats = HashMap<Long, SpeedStats>()

    /** downloads that stay in the widget although they don't run: paused from it, or failed while it was shown */
    private val kept = MutableStateFlow<Set<Long>>(emptySet())

    /** draw now instead of at the next second, after a click */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private class SpeedStats {
        var peak = 0L
        private var sum = 0L
        private var count = 0
        val average get() = if (count == 0) 0L else sum / count
        fun add(speed: Long) {
            if (speed <= 0) return
            peak = maxOf(peak, speed)
            sum += speed
            count++
        }
    }

    private data class Mode(val enabled: Boolean, val hasItems: Boolean, val previewRequest: Int)

    private var booted = false

    fun boot(appComponent: AppComponent) {
        if (booted) return
        booted = true
        val actions = actions(appComponent)
        val downloading = monitor.activeDownloadCount.map { it > 0 }.distinctUntilChanged()
        scope.launch(Dispatchers.Main) {
            launch { downloading.collect { if (!it) hiddenForNow.value = false } }
            val hasItems = combine(downloading, kept) { active, kept -> active || kept.isNotEmpty() }
            combine(options.enabled, hasItems, hiddenForNow, previewRequest) { enabled, hasItems, hidden, preview ->
                Mode(enabled = enabled && !hidden, hasItems = hasItems, previewRequest = preview)
            }.distinctUntilChanged().collectLatest { mode ->
                when {
                    !mode.enabled -> close()
                    mode.hasItems -> showDownloads(actions)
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
            // stays in the widget, to be resumed there
            kept.update { it + lastIds }
            scope.launch { downloadSystem.stopAnything() }
        }

        override fun pause(ids: List<Long>) = act(ids) { downloadSystem.manualPause(it) }
        override fun resume(ids: List<Long>) = act(ids) { downloadSystem.userManualResume(it) }
        override fun reconnect(id: Long) = act(listOf(id)) {
            if (isActive(id)) {
                downloadSystem.manualPause(id)
                withTimeoutOrNull(10.seconds) { while (isActive(id)) delay(100) }
                // the queues have to see that it stopped before it starts again
                delay(700)
            }
            downloadSystem.userManualResume(id)
        }

        override fun setFirst(id: Long, first: Boolean) = act(listOf(id)) {
            if (first) priority.downloadFirst(listOf(id)) else priority.remove(listOf(id))
        }

        override fun remove(id: Long) = act(listOf(id)) {
            downloadSystem.removeDownload(id, alsoRemoveFile = true, context = RemovedBy(User))
        }

        private fun isActive(id: Long) =
            monitor.activeDownloadListFlow.value.any { it.id == id && it.status is DownloadJobStatus.IsActive }

        private fun act(ids: List<Long>, action: suspend (Long) -> Unit) {
            kept.update { it + ids }
            scope.launch {
                ids.forEach { action(it) }
                // the monitor needs a moment to see it
                repeat(3) {
                    delay(250)
                    wake.trySend(Unit)
                }
            }
        }

        override fun selectTemplate(template: ProgressWidgetTemplate) {
            options.template.value = template
        }

        override fun moved(position: ProgressWidgetOptions.Position) {
            options.position.value = position
        }

        override fun hideForNow() {
            if (monitor.activeDownloadCount.value > 0) hiddenForNow.value = true
            kept.value = emptySet()
            close()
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
        stats.clear()
        kept.value = emptySet()
    }

    private suspend fun showDownloads(actions: ProgressWidgetActions) = coroutineScope {
        handledPreview = previewRequest.value
        // the monitor only measures while somebody collects this flow, e.g. the main window, which may be closed
        launch(Dispatchers.Default) { monitor.activeDownloadListFlow.collect {} }
        val history = ArrayDeque(lastState?.history.orEmpty())
        var lastMeasured = 0L
        while (true) {
            val all = monitor.activeDownloadListFlow.value
            val active = all.filter { it.status is DownloadJobStatus.IsActive }
            // a failure stays visible, so that it can be tried again here
            val failed = all.filter { it.id in lastIds && it.isFailed() }.map { it.id }
            if (active.isNotEmpty() || lastIds.isNotEmpty()) {
                // what is finished or removed isn't in the list any more
                kept.update { kept -> (kept + failed).filterTo(HashSet()) { id -> all.any { it.id == id } } }
            }
            val shown = all.filter { it.status is DownloadJobStatus.IsActive || it.id in kept.value }
                .sortedWith(compareBy({ priority.items.value.indexOf(it.id).takeIf { place -> place >= 0 } ?: Int.MAX_VALUE }, { it.dateAdded }))
            if (shown.isEmpty()) {
                // not measured yet
                delay(200)
                continue
            }
            val now = System.nanoTime()
            if (now - lastMeasured > 900_000_000L) {
                lastMeasured = now
                if (active.isNotEmpty()) {
                    history.addLast(active.sumOf { it.speed.coerceAtLeast(0) })
                    if (history.size > ProgressWidgetPainter.HISTORY_SECONDS) history.removeFirst()
                }
                active.forEach { stats.getOrPut(it.id) { SpeedStats() }.add(it.speed) }
            }
            val state = stateOf(shown, active, history.toList())
            lastIds = shown.mapTo(HashSet()) { it.id }
            lastState = state
            openWindow(actions).show(state, visible = !FullScreen.isActive())
            withTimeoutOrNull(1.seconds) { wake.receive() }
        }
    }

    private fun ProcessingDownloadItemState.isFailed(): Boolean {
        val status = status
        return status is DownloadJobStatus.Canceled && !ExceptionUtils.isNormalCancellation(status.e)
    }

    /** "Completed" or "Paused" for a moment, then the widget goes away */
    private suspend fun showResult() {
        val state = lastState
        val items = lastIds.mapNotNull { downloadSystem.getDownloadItemById(it) }
        val failed = items.filter { it.status == DownloadStatus.Error }
        if (state != null && failed.isNotEmpty()) {
            // stays, so that it can be tried again here
            kept.value = failed.mapTo(HashSet()) { it.id }
            return
        }
        val message = when {
            items.isEmpty() -> null // removed by the user
            items.all { it.status == DownloadStatus.Completed } -> "Completed"
            else -> "Paused"
        }
        if (state != null && message != null) {
            window?.show(
                state.copy(
                    percent = if (message == "Completed") 100 else state.percent,
                    speed = 0,
                    timeLeft = null,
                    message = message,
                    isPaused = false,
                    items = emptyList(),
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

    private fun stateOf(
        shown: List<ProcessingDownloadItemState>,
        active: List<ProcessingDownloadItemState>,
        history: List<Long>,
    ): ProgressWidgetState {
        val speed = active.sumOf { it.speed.coerceAtLeast(0) }
        val single = shown.singleOrNull()
        val sizesKnown = shown.all { it.contentLength > 0 }
        val done = shown.sumOf { it.progress }
        val total = shown.sumOf { it.contentLength }
        val percents = shown.mapNotNull { it.percent }
        return ProgressWidgetState(
            title = single?.name ?: "${shown.size} downloads",
            percent = when {
                single != null -> single.percent
                sizesKnown -> (done * 100 / total).toInt()
                percents.size == shown.size -> percents.average().toInt()
                else -> null
            }?.coerceIn(0, 100),
            speed = speed,
            speedText = speedText(speed),
            sizeText = sizeText(done, total.takeIf { sizesKnown }),
            timeLeft = when {
                speed <= 0 -> null
                single != null -> single.remainingTime
                sizesKnown -> active.sumOf { it.contentLength - it.progress } / speed
                else -> null
            }?.let(::timeText),
            message = when {
                active.isEmpty() -> if (shown.any { it.isFailed() }) "Failed" else "Paused"
                active.all { it.status is DownloadJobStatus.Retrying } -> "Retrying…"
                else -> null
            },
            history = history,
            isPaused = active.isEmpty(),
            items = shown.map(::itemOf),
        )
    }

    private fun itemOf(item: ProcessingDownloadItemState): ProgressWidgetItem {
        val status = item.status
        val isActive = status is DownloadJobStatus.IsActive
        val stats = stats[item.id]
        val connections = item.parts.count { it.status is PartDownloadStatus.IsActive }
        return ProgressWidgetItem(
            id = item.id,
            name = item.name,
            percent = item.percent?.coerceIn(0, 100),
            summary = when {
                status is DownloadJobStatus.Retrying -> "Retrying…"
                status is DownloadJobStatus.PreparingFile -> "Preparing the file"
                isActive -> listOfNotNull(speedText(item.speed), item.remainingTime?.let { "${timeText(it)} left" })
                    .joinToString("  ·  ")

                item.isFailed() -> "Failed: " +
                        ((status as DownloadJobStatus.Canceled).e.let { it.localizedMessage ?: it::class.simpleName })

                item.isWaiting -> "Waiting"
                else -> "Paused"
            },
            isActive = isActive,
            canContinueLater = item.supportResume != false,
            priority = priority.items.value.indexOf(item.id) + 1,
            isBoosted = priority.boosted.value == item.id,
            details = buildList {
                add("Server" to serverOf(item.downloadLink))
                if (stats != null && stats.peak > 0) {
                    add("Server speed" to "${speedText(stats.average)} average, ${speedText(stats.peak)} peak")
                }
                if (connections > 0) {
                    add("Connections" to "$connections  ·  ${speedText(item.speed / connections)} each")
                }
                add("Downloaded" to sizeText(item.progress, item.contentLength.takeIf { it > 0 }))
                add(
                    "Can resume" to when (item.supportResume) {
                        true -> "Yes"
                        false -> "No, pausing starts it over"
                        null -> "Not known yet"
                    }
                )
                add("Folder" to item.folder.let { if (it.length > 38) "…" + it.takeLast(37) else it })
            },
        )
    }

    private fun serverOf(link: String): String = when {
        link.startsWith("magnet:", true) -> "BitTorrent peers"
        else -> runCatching { URI(link).host }.getOrNull()?.removePrefix("www.") ?: "-"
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
