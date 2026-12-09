package com.abdownloadmanager.desktop.postaction

import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.checksum.ChecksumVerifier
import com.abdownloadmanager.shared.util.checksum.ChecksumVerifyResult
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.postaction.ArchiveExtractor
import ir.amirab.downloader.postaction.ArchiveInfo
import ir.amirab.downloader.postaction.CommandTemplate
import ir.amirab.downloader.postaction.MediaConverter
import ir.amirab.downloader.postaction.ToolTimeoutException
import ir.amirab.util.osfileutil.FileUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.hours

/** MyIDM: what the post-download actions did for one download; shown as a notification */
data class PostActionReport(
    val item: IDownloadItem,
    val done: List<String>,
    val failures: List<String>,
)

/**
 * MyIDM: runs the post-download actions (D-035) of completed downloads, one download after the other, apart from the
 * download manager's own completion actions (an extract of many GB must not hold them up).
 *
 * Order: wait for the checksum check (a download with an expected checksum that does not match gets no actions) → extract
 * → convert → command → open folder. A failing step is reported and the others still run.
 */
class PostDownloadActionRunner(
    private val scope: CoroutineScope,
    private val options: PostDownloadOptionsStorage,
    private val categoryManager: CategoryManager,
    private val checksumVerifier: ChecksumVerifier,
    private val extractor: ArchiveExtractor,
    private val converter: MediaConverter,
    private val fileUtils: FileUtils,
    private val logFile: File,
    private val getOutputFile: (IDownloadItem) -> File,
) {
    private val queue = Channel<IDownloadItem>(Channel.UNLIMITED)
    private val _reports = MutableSharedFlow<PostActionReport>(extraBufferCapacity = 16)
    val reports: SharedFlow<PostActionReport> = _reports.asSharedFlow()

    @Volatile
    private var started = false

    @Synchronized
    fun boot() {
        if (started) return
        started = true
        scope.launch {
            for (item in queue) {
                try {
                    process(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    log(item, "error: $e")
                    _reports.tryEmit(PostActionReport(item, emptyList(), listOf(e.message ?: e.toString())))
                }
            }
        }
    }

    /** called when a download completes; returns at once */
    fun enqueue(item: IDownloadItem) {
        val set = options.current().forCategory(categoryIdOf(item))
        if (set.isEmpty) return
        boot()
        queue.trySend(item)
    }

    private fun categoryIdOf(item: IDownloadItem): Long? =
        categoryManager.getCategories().firstOrNull { item.id in it.items }?.id

    private suspend fun process(item: IDownloadItem) {
        // the settings at the time the actions run
        val set = options.current().forCategory(categoryIdOf(item))
        if (set.isEmpty) return
        val file = getOutputFile(item)
        val done = mutableListOf<String>()
        val failures = mutableListOf<String>()
        if (!file.exists()) {
            report(item, done, listOf("the downloaded file is not there any more"))
            return
        }
        if (item.fileChecksum != null) {
            val result = withTimeoutOrNull(6.hours) {
                checksumVerifier.states.first { it[item.id] is ChecksumVerifyResult }[item.id] as ChecksumVerifyResult
            }
            if (result !is ChecksumVerifyResult.Matched) {
                report(item, done, listOf("no actions: the checksum check did not pass"))
                return
            }
        }
        var openTarget = file

        suspend fun step(name: String, block: suspend () -> String?) {
            try {
                block()?.let { done.add(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ToolTimeoutException) {
                failures.add("$name: ${e.message}")
            } catch (e: Throwable) {
                failures.add("$name: ${e.message ?: e}")
            }
        }

        if (set.extract && file.isFile) step("Extract") {
            when (val info = ArchiveExtractor.inspect(file.name)) {
                is ArchiveInfo.Archive -> {
                    val result = extractor.extract(file, set.deleteArchive)
                    openTarget = result.output
                    "extracted ${result.fileCount} file(s) to \"${result.output.name}\" (${result.tool})" +
                            if (set.deleteArchive) ", archive deleted" else ""
                }

                ArchiveInfo.LaterVolume, ArchiveInfo.NotAnArchive -> null
            }
        }
        val preset = set.convert.preset
        if (preset != null && file.isFile && MediaConverter.isMedia(file)) step("Convert") {
            val output = converter.convert(file, preset)
            "converted to \"${output.name}\""
        }
        if (set.command.isNotBlank()) step("Command") {
            val result = CommandTemplate.parse(set.command).run(CommandTemplate.values(file), file.absoluteFile.parentFile)
            log(item, "command output: ${result.tail(20)}")
            if (!result.isSuccess) error("exit code ${result.exitCode}: ${result.tail(2)}")
            "command finished"
        }
        if (set.openFolder) step("Open folder") {
            if (openTarget.isDirectory) fileUtils.openFolder(openTarget) else fileUtils.openFolderOfFile(openTarget)
            null
        }
        report(item, done, failures)
    }

    private fun report(item: IDownloadItem, done: List<String>, failures: List<String>) {
        done.forEach { log(item, "done: $it") }
        failures.forEach { log(item, "failed: $it") }
        if (done.isNotEmpty() || failures.isNotEmpty()) _reports.tryEmit(PostActionReport(item, done, failures))
    }

    @Synchronized
    private fun log(item: IDownloadItem, text: String) {
        runCatching {
            logFile.parentFile?.mkdirs()
            if (logFile.length() > 1024 * 1024) {
                // keep the newer half
                val kept = logFile.readText().takeLast(512 * 1024)
                logFile.writeText(kept.substringAfter('\n'))
            }
            val time = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME).take(19)
            logFile.appendText("$time #${item.id} ${item.name}: $text\n")
        }
    }
}
