package ir.amirab.downloader.postaction

import ir.amirab.downloader.ytdlp.ToolFinder
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** MyIDM: what FFmpeg makes of a downloaded media file (D-035). The original file is kept. */
enum class ConvertPreset(val extension: String, val format: String, internal val arguments: List<String>) {
    /** audio only, MP3 192 kbit/s */
    Mp3("mp3", "mp3", listOf("-vn", "-c:a", "libmp3lame", "-b:a", "192k")),

    /** audio only, AAC 192 kbit/s in an .m4a */
    M4a("m4a", "ipod", listOf("-vn", "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart")),

    /** video H.264 + AAC in an .mp4 that plays almost everywhere */
    Mp4(
        "mp4", "mp4",
        listOf(
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart",
        ),
    );
}

class ConvertException(message: String) : Exception(message)

class MediaConverter(
    private val toolsFolder: () -> File?,
    private val timeout: Duration = 6.hours,
) {
    fun ffmpeg(): File? = ToolFinder.find(toolsFolder(), "ffmpeg")

    suspend fun convert(input: File, preset: ConvertPreset): File {
        val ffmpeg = ffmpeg() ?: throw ConvertException("FFmpeg was not found (tools folder or PATH)")
        val folder = input.absoluteFile.parentFile
        val stem = input.nameWithoutExtension
        val output = ArchiveExtractor.uniqueFile(
            folder,
            if (input.extension.equals(preset.extension, ignoreCase = true)) "$stem (converted).${preset.extension}"
            else "$stem.${preset.extension}",
        )
        val temp = File(folder, ".${output.name}.abdm-convert")
        temp.delete()
        try {
            val result = ToolProcess.run(command(ffmpeg, input, temp, preset), folder, timeout)
            if (!result.isSuccess || !temp.isFile || temp.length() == 0L) {
                // "-map 0:a:0" of an audio preset on a file without sound
                if (preset != ConvertPreset.Mp4 && "0:a:0" in result.output) {
                    throw ConvertException("the file has no audio track")
                }
                throw ConvertException("FFmpeg failed (exit code ${result.exitCode}): ${result.tail(3)}")
            }
            if (!temp.renameTo(output)) throw ConvertException("can't rename the converted file to ${output.name}")
            return output
        } finally {
            temp.delete()
        }
    }

    companion object {
        val MEDIA_EXTENSIONS = setOf(
            "mp4", "m4v", "mkv", "webm", "mov", "avi", "flv", "wmv", "ts", "mpg", "mpeg", "3gp",
            "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma",
        )

        fun isMedia(file: File) = file.extension.lowercase() in MEDIA_EXTENSIONS

        /** `file:` paths: a file name that looks like a protocol or an option is still only a file for FFmpeg */
        internal fun command(ffmpeg: File, input: File, output: File, preset: ConvertPreset) = buildList {
            add(ffmpeg.path)
            addAll(listOf("-hide_banner", "-nostdin", "-loglevel", "error", "-y"))
            addAll(listOf("-i", "file:" + input.absolutePath))
            // the first video and the first audio track only (an .mp3 can hold one track)
            if (preset == ConvertPreset.Mp4) addAll(listOf("-map", "0:v:0?", "-map", "0:a:0?"))
            else addAll(listOf("-map", "0:a:0"))
            addAll(preset.arguments)
            addAll(listOf("-f", preset.format, "file:" + output.absolutePath))
        }
    }
}
