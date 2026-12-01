package ir.amirab.downloader.testutil

import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.part.RangedParts
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalTime
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Starts [CrashWorker] processes on one data folder and reads their saved state from outside. */
class CrashHarness(val root: File) {
    /**
     * A running [CrashWorker]. Its output is copied line by line into [log] (kept in the data folder) and a
     * queue, so a test can wait for lines and still see why a worker died.
     */
    class Worker(val process: Process, val log: File) {
        private val lines = LinkedBlockingQueue<Line>()

        private sealed interface Line {
            data class Text(val text: String) : Line
            data object End : Line
        }

        private val pump = thread(isDaemon = true, name = "worker-output") {
            log.parentFile.mkdirs()
            log.appendText("---- worker pid=${process.pid()} started ${LocalTime.now()}" + System.lineSeparator())
            process.inputStream.bufferedReader().forEachLine { line ->
                log.appendText(line + System.lineSeparator())
                lines.put(Line.Text(line))
            }
            lines.put(Line.End)
        }

        /** Returns the first output line matching [predicate], or null if the process ended first. */
        fun awaitLine(predicate: (String) -> Boolean): String? {
            while (true) {
                when (val line = lines.poll(1, TimeUnit.SECONDS) ?: continue) {
                    Line.End -> return null
                    is Line.Text -> if (predicate(line.text)) return line.text
                }
            }
        }

        fun awaitStarted(): Boolean = awaitLine { it.startsWith("ID=") } != null

        fun awaitResult(): String? =
            awaitLine { it == "DONE" || it.startsWith("CANCELED") || it.startsWith("UNEXPECTED") }

        val isAlive: Boolean get() = process.isAlive

        fun logTail(n: Int = 30): String =
            runCatching { log.readLines().takeLast(n).joinToString(System.lineSeparator()) }.getOrDefault("")

        fun kill() {
            process.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
            pump.join(5_000)
        }
    }

    private var started = 0

    fun start(vararg args: String): Worker {
        val java = ProcessHandle.current().info().command().orElse("java")
        val process = ProcessBuilder(
            java, "-cp", System.getProperty("java.class.path"),
            CrashWorker::class.java.name, root.absolutePath, *args,
        ).redirectErrorStream(true).start()
        return Worker(process, File(root, "worker-logs/worker-${++started}.log"))
    }

    data class SavedState(val item: IDownloadItem, val file: File, val parts: RangedParts?) {
        val progress: Long get() = parts?.list?.sumOf { it.howMuchProceed() } ?: 0L
    }

    /** Reads saved state with a fresh (non-running) fixture, the way a restarted app would. */
    fun savedState(): SavedState? = runBlocking {
        val f = EngineFixture(root)
        try {
            val item = f.manager.getDownloadList().singleOrNull() ?: return@runBlocking null
            SavedState(item, File(item.folder, item.name), f.partsDb.getParts(item.id) as? RangedParts)
        } finally {
            f.close()
        }
    }

    /** Waits until the saved progress reaches [atLeast]; fails at once if [worker] dies meanwhile. */
    fun awaitProgress(atLeast: Long, timeoutMs: Long, worker: Worker? = null): Long {
        val deadline = System.currentTimeMillis() + timeoutMs
        var progress = 0L
        while (System.currentTimeMillis() < deadline) {
            if (worker != null && !worker.isAlive) {
                Thread.sleep(500) // let the output pump finish
                error("worker died at progress $progress:" + System.lineSeparator() + worker.logTail())
            }
            progress = runCatching { savedState()?.progress ?: 0L }.getOrDefault(0L)
            if (progress >= atLeast) break
            Thread.sleep(200)
        }
        return progress
    }

    /**
     * Checks that every byte the saved parts claim is present in the output file, using [expectedAt] to get
     * the expected bytes of a range (or only that the claimed ranges are inside the file when it is null).
     * Returns the claimed byte count.
     */
    fun verifySavedBytesOnDisk(expectedAt: ((from: Long, length: Int) -> ByteArray)?): Long {
        val state = savedState() ?: return 0
        val parts = state.parts ?: return 0
        var claimed = 0L
        RandomAccessFile(state.file, "r").use { raf ->
            for (part in parts.list) {
                val length = (part.current - part.from).toInt()
                if (length <= 0) continue
                check(part.current <= raf.length()) { "part ${part.from}..${part.current} is past the end of the file" }
                if (expectedAt != null) {
                    val buf = ByteArray(length)
                    raf.seek(part.from)
                    raf.readFully(buf)
                    check(buf.contentEquals(expectedAt(part.from, length))) {
                        "saved progress of part ${part.from}..${part.current} is not on disk"
                    }
                }
                claimed += length
            }
        }
        return claimed
    }
}
