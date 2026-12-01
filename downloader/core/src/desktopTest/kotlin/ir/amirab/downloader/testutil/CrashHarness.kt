package ir.amirab.downloader.testutil

import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.part.RangedParts
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** Starts [CrashWorker] processes on one data folder and reads their saved state from outside. */
class CrashHarness(val root: File) {
    class Worker(val process: Process) {
        private val reader = process.inputStream.bufferedReader()

        /** Returns the first output line matching [predicate], or null if the process ended first. */
        fun awaitLine(predicate: (String) -> Boolean): String? {
            while (true) {
                val line = reader.readLine() ?: return null
                if (predicate(line)) return line
            }
        }

        fun awaitStarted(): Boolean = awaitLine { it.startsWith("ID=") } != null

        fun awaitResult(): String? =
            awaitLine { it == "DONE" || it.startsWith("CANCELED") || it.startsWith("UNEXPECTED") }

        fun kill() {
            process.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
        }
    }

    fun start(vararg args: String): Worker {
        val java = ProcessHandle.current().info().command().orElse("java")
        return Worker(
            ProcessBuilder(
                java, "-cp", System.getProperty("java.class.path"),
                CrashWorker::class.java.name, root.absolutePath, *args,
            ).redirectErrorStream(true).start()
        )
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

    fun awaitProgress(atLeast: Long, timeoutMs: Long): Long {
        val deadline = System.currentTimeMillis() + timeoutMs
        var progress = 0L
        while (System.currentTimeMillis() < deadline) {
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
