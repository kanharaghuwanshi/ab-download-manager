package ir.amirab.downloader.ytdlp

import ir.amirab.downloader.downloaditem.ytdlp.YtDlpErrors
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpEvent
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpException
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpInfo
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpRequest
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTemporaryException
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTool
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTrackProgress
import ir.amirab.util.HttpUrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * MyIDM: [YtDlpTool] with a real yt-dlp process.
 *
 * [command]: how to start yt-dlp; a function because it may have to be downloaded first.
 * [proxyEnvironment]: variables for a link. Not arguments, a proxy password would be visible to every process.
 */
class ExternalYtDlp(
    private val toolsFolder: File,
    private val command: suspend () -> List<String>,
    private val proxyEnvironment: (link: String) -> Map<String, String> = { emptyMap() },
) : YtDlpTool {
    // the app is closed in the middle of a download
    private val running = ConcurrentHashMap.newKeySet<ProcessHandle>().also { set ->
        Runtime.getRuntime().addShutdownHook(thread(start = false, name = "end-yt-dlp") { set.forEach(::endTree) })
    }

    private val cacheFolder get() = File(toolsFolder, "yt-dlp-cache")

    // YouTube needs one, see https://github.com/yt-dlp/yt-dlp/wiki/EJS
    private fun jsRuntime() = listOf("deno", "node", "bun").firstNotNullOfOrNull { ToolFinder.find(toolsFolder, it) }
    private fun ffmpeg() = ToolFinder.find(toolsFolder, "ffmpeg")

    override suspend fun info(link: String): YtDlpInfo {
        requireLink(link)
        val output = StringBuilder()
        val result = execute(link, YtDlpArguments.info(link, cacheFolder, jsRuntime()), null) {
            synchronized(output) { output.appendLine(it) }
        }
        if (result.exitCode != 0) throw YtDlpErrors.of(result.stderr, result.exitCode)
        return YtDlpInfo.parse(output.toString())
    }

    override suspend fun download(request: YtDlpRequest, onEvent: (YtDlpEvent) -> Unit): File {
        requireLink(request.link)
        var file: File? = null
        rollBack(request.folder)
        // without it yt-dlp leaves video and audio in two files
        val ffmpeg = ffmpeg() ?: throw YtDlpException.FFmpegMissing()
        val arguments = YtDlpArguments.download(request, cacheFolder, jsRuntime(), ffmpeg)
        val result = execute(request.link, arguments, request.folder) { line ->
            if (line.startsWith(YtDlpArguments.MARK + "F|")) {
                file = File(line.removePrefix(YtDlpArguments.MARK + "F|"))
            } else {
                parse(line)?.let(onEvent)
            }
        }
        if (result.exitCode == YtDlpArguments.BREAK_MATCH_EXIT_CODE) {
            info(request.link) // tells the reason
            throw YtDlpException.Live()
        }
        if (result.exitCode != 0) {
            val error = YtDlpErrors.of(result.stderr, result.exitCode)
            if ("HTTP Error 416" in error.message.orEmpty()) {
                // more on the disk than on the server: the file there is another one now
                partialFiles(request.folder).forEach { it.delete() }
                throw YtDlpTemporaryException(error.message.orEmpty())
            }
            throw error
        }
        val folder = request.folder.canonicalFile
        return file?.canonicalFile?.takeIf { it.isFile && it.parentFile == folder }
            ?: throw YtDlpException.Failed("yt-dlp has not written a file")
    }

    /**
     * Every end of yt-dlp may be a hard one (pause, crash), so only what is safe is continued:
     * - One partial file is continued at its end. The end is loaded again: after a power cut it may be damaged, and when the
     *   file was already complete servers refuse the empty rest (HTTP 416) and the download could never be finished.
     * - Fragments: yt-dlp appends a fragment first and writes its state after that, in between the fragment would be added
     *   twice. Complete fragments have their final name, so the file is put together again from them (--keep-fragments).
     */
    private fun rollBack(folder: File) {
        val names = folder.list().orEmpty().filter { it.startsWith("media.") }
        val fragmented = names.filter { it.endsWith(".ytdl") }.map { it.removeSuffix(".ytdl") + ".part" } +
                names.filter { it.contains(FRAGMENT) }.map { it.substringBefore(FRAGMENT) + ".part" }
        names.filter { it.endsWith(".ytdl") || it in fragmented || it.contains(FRAGMENT) && it.endsWith(".part") }
            .forEach { File(folder, it).delete() }
        partialFiles(folder).forEach { file ->
            val length = file.length() - ROLL_BACK
            if (length <= 0) file.delete() else RandomAccessFile(file, "rw").use { it.setLength(length) }
        }
    }

    private fun partialFiles(folder: File): List<File> = folder.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith("media.") && it.name.endsWith(".part") && !it.name.contains(FRAGMENT) }

    private fun requireLink(link: String) {
        if (!HttpUrlUtils.isValidUrl(link)) throw YtDlpException.Failed("only http(s) links are supported")
    }

    private class Result(val exitCode: Int, val stderr: String)

    private suspend fun execute(
        link: String,
        arguments: List<String>,
        folder: File?,
        onLine: (String) -> Unit,
    ): Result = withContext(Dispatchers.IO) {
        val builder = ProcessBuilder(command() + arguments)
        builder.environment().apply {
            // python settings of the user must not change what we read
            keys.removeIf { it.uppercase().startsWith("PYTHON") }
            put("PYTHONUNBUFFERED", "1")
            put("PYTHONIOENCODING", "utf-8")
            putAll(proxyEnvironment(link))
        }
        cacheFolder.mkdirs()
        builder.directory(folder ?: cacheFolder)
        val process = builder.start()
        running += process.toHandle()
        try {
            folder?.let { rememberProcess(it, process.toHandle()) }
            process.outputStream.close()
            val stderr = StringBuilder()
            val out = process.inputStream.readLines("yt-dlp-output", onLine)
            val err = process.errorStream.readLines("yt-dlp-errors") { line ->
                if (line.startsWith(YtDlpArguments.MARK)) onLine(line)
                else synchronized(stderr) {
                    stderr.appendLine(line)
                    if (stderr.length > MAX_LOG) stderr.delete(0, stderr.length - MAX_LOG)
                }
            }
            process.onExit().await()
            out.join(TimeUnit.SECONDS.toMillis(5))
            err.join(TimeUnit.SECONDS.toMillis(5))
            Result(process.exitValue(), synchronized(stderr) { stderr.toString() })
        } finally {
            withContext(NonCancellable) {
                // a normal end, too: something it has started may still be there
                endTree(process.toHandle())
                running -= process.toHandle()
                folder?.let { pidFile(it).delete() }
            }
        }
    }

    private fun InputStream.readLines(name: String, onLine: (String) -> Unit): Thread =
        thread(isDaemon = true, name = name) {
            runCatching { bufferedReader(Charsets.UTF_8).forEachLine { line -> runCatching { onLine(line) } } }
        }

    /**
     * The official yt-dlp.exe is only a starter, the real work is done by its child (and ffmpeg by a child of that).
     * Ending the starter alone leaves them running.
     */
    private fun endTree(handle: ProcessHandle) {
        val all = descendants(handle) + listOf(handle)
        all.forEach { it.destroyForcibly() }
        // the list is from before the end of the parent, a child may have been started in between
        val late = all.flatMap { descendants(it) }.onEach { it.destroyForcibly() }
        (all + late).forEach { runCatching { it.onExit().get(5, TimeUnit.SECONDS) } }
    }

    private fun descendants(handle: ProcessHandle): List<ProcessHandle> = handle.descendants().toList()

    // pid and start time of everything that belongs to a running download, for after a crash of the app
    private fun pidFile(folder: File) = File(folder, "yt-dlp.pid")

    private fun rememberProcess(folder: File, handle: ProcessHandle) {
        val start = handle.info().startInstant().orElse(null) ?: return
        pidFile(folder).writeText("${handle.pid()} ${start.toEpochMilli()}")
    }

    override fun endLeftOver(folder: File) {
        val file = pidFile(folder)
        val (pid, start) = runCatching { file.readText().trim().split(' ').map { it.toLong() } }.getOrNull()
            ?.takeIf { it.size == 2 } ?: return
        // pids are used again by other programs: the start time has to be the same
        val handle = ProcessHandle.of(pid).orElse(null)
        if (handle != null && handle.info().startInstant().orElse(null)?.toEpochMilli() == start) endTree(handle)
        file.delete()
    }

    internal companion object {
        private const val MAX_LOG = 20_000
        private const val ROLL_BACK = 64 * 1024L
        private const val FRAGMENT = ".part-Frag"
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(line: String): YtDlpEvent? {
            if (!line.startsWith(YtDlpArguments.MARK)) return null
            val fields = line.removePrefix(YtDlpArguments.MARK).split('|')
            return when (fields[0]) {
                "I" -> {
                    val formats = runCatching { json.parseToJsonElement(line.substringAfter("${YtDlpArguments.MARK}I|")) }
                        .getOrNull() as? JsonArray
                    // one file with both video and audio has no list, its track comes with the first progress
                    formats?.filterIsInstance<JsonObject>()?.mapNotNull { format ->
                        val id = (format["format_id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                        val size = listOf("filesize", "filesize_approx")
                            .firstNotNullOfOrNull { (format[it] as? JsonPrimitive)?.doubleOrNull }
                        YtDlpTrackProgress(id, 0, size?.toLong()?.takeIf { it > 0 })
                    }?.takeIf { it.isNotEmpty() }?.let(YtDlpEvent::Started)
                }

                "P" -> {
                    if (fields.size < 6) return null
                    val (_, id, status, downloaded, total) = fields
                    val size = number(total) ?: number(fields[5])
                    // "finished" may come without the downloaded bytes when the file was complete before
                    val done = number(downloaded) ?: size.takeIf { status == "finished" } ?: return null
                    YtDlpEvent.Progress(YtDlpTrackProgress(id, done, size?.coerceAtLeast(done)))
                }

                "M" -> YtDlpEvent.PostProcessing
                else -> null
            }
        }

        // "NA" when unknown, "1234.5" for estimates
        private fun number(text: String): Long? = text.toDoubleOrNull()?.toLong()?.takeIf { it >= 0 }
    }
}
