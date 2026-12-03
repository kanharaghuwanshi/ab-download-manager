package ir.amirab.downloader.testutil

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.system.exitProcess

/**
 * Stands in for yt-dlp.exe. Like the official one it is only a starter: the work is done by a child process, which goes
 * on when the starter or the reader of its output is killed. The behaviour depends on the link, see [Worker].
 *
 * State (attempt counter, arguments, writer lock) is kept in the folder `fake-state` next to the download folder.
 */
object FakeYtDlp {
    private val java = File(System.getProperty("java.home"), "bin/java").path
    private fun commandOf(main: String) = listOf(java, "-Xshare:auto", "-XX:TieredStopAtLevel=1", "-cp", System.getProperty("java.class.path"), main)

    fun command() = commandOf("ir.amirab.downloader.testutil.FakeYtDlp")

    const val VIDEO_SIZE = 3_000_000
    const val AUDIO_SIZE = 1_000_000

    fun track(size: Int, seed: Int) = ByteArray(size) { ((it * 31 + it / 251 + seed) and 0xff).toByte() }

    /** "merged" file of a finished download */
    fun expected(height: Int = 1080): ByteArray = track(VIDEO_SIZE, height) + track(AUDIO_SIZE, 7)

    @JvmStatic
    fun main(args: Array<String>) {
        // the argument list is too long for a command line on Windows together with the class path: pass it in a file
        val file = File.createTempFile("fake-ytdlp", ".args").apply { writeText(args.joinToString("\n")) }
        val child = ProcessBuilder(commandOf("ir.amirab.downloader.testutil.Worker") + file.path).inheritIO().start()
        exitProcess(child.waitFor())
    }
}

object Worker {
    private const val MARK = "ABDM|"

    @JvmStatic
    fun main(params: Array<String>) {
        val file = File(params[0])
        val args = file.readText().lines().also { file.delete() }
        val link = args.last()
        val mode = link.substringAfterLast('/')
        if ("-J" in args) info(mode) else download(args, mode)
    }

    private fun fail(message: String, code: Int = 1): Nothing {
        System.err.println("WARNING: something unimportant")
        System.err.println(message)
        exitProcess(code)
    }

    private fun info(mode: String) {
        when (mode) {
            "live" -> println("""{"title":"t","is_live":true,"formats":[]}""")
            "playlist" -> println("""{"_type":"playlist","entries":[{}]}""")
            "unsupported" -> fail("ERROR: Unsupported URL: https://example.com")
            else -> println("""{"title":"Nice: video?","duration":12.5,"formats":[{"format_id":"1","height":1080,"width":1920,"vcodec":"avc1","acodec":"none","filesize":10}]}""")
        }
    }

    private fun download(args: List<String>, mode: String) {
        val template = File(args[args.indexOf("-o") + 1])
        val folder = template.parentFile
        val state = File(folder.parentFile, "fake-state").apply { mkdirs() }
        File(state, "args").writeText(args.joinToString("\n"))
        val attempt = File(state, "attempts").let { f -> (f.takeIf { it.exists() }?.readText()?.toInt() ?: 0) + 1 }
        File(state, "attempts").writeText("$attempt")
        File(state, "worker.pid").writeText("${ProcessHandle.current().pid()}")
        when (mode) {
            "live", "playlist" -> exitProcess(101)
            "drm" -> fail("ERROR: [x] This video is DRM protected")
            "unsupported" -> fail("ERROR: Unsupported URL: https://example.com")
            "forbidden" -> fail("ERROR: unable to download video data: HTTP Error 403: Forbidden")
            "offline" -> if (attempt <= 2) fail("ERROR: [x] Unable to download webpage: <urlopen error [Errno 11001] getaddrinfo failed>")
            "nofile" -> exitProcess(0)
        }
        // a second writer at the same time would damage the file
        val lock = RandomAccessFile(File(state, "lock"), "rw").channel.tryLock()
        if (lock == null) {
            File(state, "two-writers").writeText("$attempt")
            fail("ERROR: two writers")
        }
        val height = Regex("height=(\\d+)").find(args[args.indexOf("-f") + 1])?.groupValues?.get(1)?.toInt() ?: 1080
        val video = FakeYtDlp.track(FakeYtDlp.VIDEO_SIZE, height)
        val audio = FakeYtDlp.track(FakeYtDlp.AUDIO_SIZE, 7)
        val single = mode == "single"
        println(
            if (single) "${MARK}I|NA"
            else """${MARK}I|[{"format_id": "v$height", "filesize": ${video.size}}, {"format_id": "a|7", "filesize": null, "filesize_approx": ${audio.size}.5}]"""
        )
        val out = File(folder, "media.v$height.mp4")
        if (mode == "fragments") {
            val part = File(folder, "media.frag.mp4.part")
            fragments(part, video, "--keep-fragments" in args)
            out.writeBytes(part.readBytes())
        } else if (!out.exists()) {
            val v = track(File(folder, "media.v$height.part"), "v$height", video, if (mode == "slow" || mode == "slowest") 30 else 8)
            if (single) out.writeBytes(v.readBytes()) else {
                val a = track(File(folder, "media.a.part"), "a", audio, 8)
                System.err.println("${MARK}M|started")
                out.writeBytes(v.readBytes() + a.readBytes())
                a.delete()
            }
            v.delete()
        }
        println("${MARK}F|${if (mode == "outside") File(folder.parentFile, "evil.mp4").apply { writeText("x") } else out}")
    }

    /**
     * The way yt-dlp handles fragments: every one is loaded into a file of its own (renamed when complete), then appended
     * to the partial file, and only after that the state file is written. Without a state file it appends from the first
     * fragment on, to whatever there is.
     */
    private fun fragments(part: File, data: ByteArray, keep: Boolean) {
        val state = File(part.path.removeSuffix(".part") + ".ytdl")
        val size = 50_000
        for (index in (state.takeIf { it.exists() }?.readText()?.toInt() ?: 0) until data.size / size) {
            val fragment = File("${part.path}-Frag${index + 1}")
            if (!fragment.exists()) {
                val loading = File("${fragment.path}.part")
                loading.writeBytes(data.copyOfRange(index * size, index * size + size / 2))
                Thread.sleep(10)
                loading.appendBytes(data.copyOfRange(index * size + size / 2, (index + 1) * size))
                Files.move(loading.toPath(), fragment.toPath())
            }
            part.appendBytes(fragment.readBytes())
            println("${MARK}P|frag|downloading|${part.length()}|NA|${data.size}.0")
            Thread.sleep(10)
            state.writeText("${index + 1}")
            if (!keep) fragment.delete()
        }
        state.delete()
    }

    private fun track(file: File, id: String, data: ByteArray, delay: Long): File {
        RandomAccessFile(file, "rw").use { out ->
            var position = out.length().toInt()
            // what a server answers to yt-dlp when there is nothing left to ask for
            if (position >= data.size) fail("ERROR: unable to download video data: HTTP Error 416: Requested range not satisfiable")
            out.seek(position.toLong())
            while (position < data.size) {
                val count = minOf(50_000, data.size - position)
                out.write(data, position, count)
                position += count
                println("${MARK}P|$id|downloading|$position|${data.size}|NA")
                Thread.sleep(delay)
            }
        }
        println("${MARK}P|$id|finished|NA|${data.size}|NA")
        return file
    }
}
