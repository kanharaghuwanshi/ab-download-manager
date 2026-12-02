package ir.amirab.downloader.media

import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * MyIDM: [MediaMuxer] using an external ffmpeg process (stream copy only).
 * ffmpeg is looked up in [toolsFolder] first, then on the PATH.
 */
class FFmpegMediaMuxer(
    private val toolsFolder: () -> File?,
) : MediaMuxer {
    private val executableName =
        if (System.getProperty("os.name").orEmpty().startsWith("Windows", true)) "ffmpeg.exe" else "ffmpeg"

    private fun find(): File? {
        val folders = listOfNotNull(toolsFolder()) + System.getenv("PATH").orEmpty()
            .split(File.pathSeparatorChar)
            .filter { it.isNotBlank() }
            .map { File(it.trim('"')) }
        // only absolute folders: never run an ffmpeg.exe that happens to be in the working directory
        return folders.filter { it.isAbsolute }.map { File(it, executableName) }.firstOrNull { it.isFile }
    }

    override fun isAvailable() = find() != null

    override fun mux(tracks: List<MediaTrack>, output: File) {
        require(tracks.isNotEmpty())
        val ffmpeg = find() ?: throw MuxerNotAvailableException()
        // Separate tracks share one timeline. By default ffmpeg moves the start of every input to 0, which puts an
        // audio that starts later than the video out of sync.
        val starts = if (tracks.size == 1) listOf(0.0) else tracks.map { (startOf(ffmpeg, it.file) ?: it.timeOffset) - it.timeOffset }
        val delays = starts.map { it - starts.min() }
        val command = buildList {
            add(ffmpeg.path)
            addAll(listOf("-hide_banner", "-nostdin", "-y", "-v", "error"))
            tracks.forEachIndexed { index, it ->
                if (delays[index] > 0.001) addAll(listOf("-itsoffset", String.format(Locale.ROOT, "%.6f", delays[index])))
                // The tracks come from the internet. The demuxer is chosen by us (not guessed), so a "segment" that
                // is really a playlist can't make ffmpeg open other files or addresses.
                addAll(listOf("-protocol_whitelist", "file", "-f", demuxerOf(it.file), "-i", it.file.absolutePath))
            }
            if (tracks.size == 1) {
                addAll(listOf("-map", "0:v?", "-map", "0:a?"))
            } else {
                addAll(listOf("-map", "0:v"))
                for (i in 1..tracks.lastIndex) addAll(listOf("-map", "$i:a"))
            }
            addAll(listOf("-c", "copy"))
            if (output.extension.lowercase() in setOf("mp4", "m4v", "mov", "m4a")) {
                addAll(listOf("-movflags", "+faststart"))
            }
            add(output.absolutePath)
        }
        val (exitCode, log) = run(command)
        if (exitCode != 0 || output.length() == 0L) {
            output.delete()
            throw MuxFailedException(log.trim().ifEmpty { "exit code $exitCode" }.take(600))
        }
    }

    /** first timestamp of a media file in seconds, as ffmpeg reports it ("Duration: ..., start: 1.400000, ...") */
    private fun startOf(ffmpeg: File, file: File): Double? {
        val (_, log) = run(
            listOf(
                ffmpeg.path, "-hide_banner", "-nostdin", "-protocol_whitelist", "file", "-f", demuxerOf(file),
                "-i", file.absolutePath,
            )
        )
        return START.find(log)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    private fun run(command: List<String>): Pair<Int, String> {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val log = StringBuilder()
        try {
            process.outputStream.close()
            val reader = thread(isDaemon = true, name = "ffmpeg-output") {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (log.length < 4000) log.appendLine(line)
                }
            }
            process.waitFor()
            reader.join(TimeUnit.SECONDS.toMillis(5))
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
        return process.exitValue() to log.toString()
    }

    private companion object {
        val START = Regex("Duration: [^\\n]*?start: (-?[\\d.]+)")
    }

    private fun demuxerOf(file: File): String {
        return MediaContainer.detect(file)?.ffmpegDemuxer
            ?: throw MuxFailedException("unknown media format in the downloaded segments")
    }
}

/** container of a media file, from its first bytes */
enum class MediaContainer(val ffmpegDemuxer: String) {
    MpegTs("mpegts"), Mp4("mov"), Adts("aac"), Mp3("mp3"), Matroska("matroska");

    companion object {
        fun detect(file: File): MediaContainer? {
            val head = file.inputStream().use { it.readNBytesCompat(1024) }
            return detect(head)
        }

        fun detect(head: ByteArray): MediaContainer? {
            fun byte(i: Int) = head.getOrNull(i)?.toInt()?.and(0xff) ?: -1
            fun ascii(from: Int, text: String) = text.indices.all { byte(from + it) == text[it].code }
            if (ascii(0, "ID3")) {
                // packed audio: an ID3 tag (timestamp) and then the audio frames
                val size = (6..9).fold(0) { acc, i -> (acc shl 7) or (byte(i) and 0x7f) } + 10
                return if (size in 11 until head.size) detect(head.copyOfRange(size, head.size)) else null
            }
            return when {
                byte(0) == 0x47 && (head.size <= 188 || byte(188) == 0x47) -> MpegTs
                listOf("ftyp", "styp", "moov", "moof", "sidx").any { ascii(4, it) } -> Mp4
                byte(0) == 0x1a && byte(1) == 0x45 && byte(2) == 0xdf && byte(3) == 0xa3 -> Matroska
                byte(0) == 0xff && (byte(1) and 0xf6) == 0xf0 -> Adts
                byte(0) == 0xff && (byte(1) and 0xe0) == 0xe0 -> Mp3
                else -> null
            }
        }

        /** the init section of common-encryption (DRM) media: an encrypted sample entry with its scheme */
        fun isEncryptedMp4(file: File): Boolean {
            val head = file.inputStream().use { it.readNBytesCompat(256 * 1024) }
            if (detect(head) != Mp4) return false
            val text = String(head, Charsets.ISO_8859_1)
            return ("encv" in text || "enca" in text) && "sinf" in text && "schm" in text
        }

        private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
            val buffer = ByteArray(n)
            var read = 0
            while (read < n) {
                val count = read(buffer, read, n - read)
                if (count < 0) break
                read += count
            }
            return buffer.copyOf(read)
        }
    }
}
