package ir.amirab.downloader.testutil

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Generates small HLS streams with FFmpeg (6 s, 1 s segments) and checks downloaded results with ffprobe/ffmpeg.
 * Tests that need it are skipped when FFmpeg is not on the PATH.
 */
class HLSTestStreams(val root: File) {
    /** one lossless-enough reference; every stream is a stream copy of it, so decoded frames must be identical */
    val reference: File by lazy {
        File(root, "reference.mp4").also {
            ffmpeg(
                "-f", "lavfi", "-i", "testsrc2=size=160x120:rate=25:duration=6",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=6",
                "-c:v", "libx264", "-preset", "ultrafast", "-g", "25", "-keyint_min", "25", "-sc_threshold", "0",
                "-pix_fmt", "yuv420p", "-c:a", "aac", it.path,
            )
        }
    }
    val referenceLow: File by lazy {
        File(root, "reference-low.mp4").also {
            ffmpeg(
                "-i", reference.path, "-vf", "scale=80:60", "-c:v", "libx264", "-preset", "ultrafast", "-g", "25",
                "-keyint_min", "25", "-sc_threshold", "0", "-c:a", "copy", it.path,
            )
        }
    }

    private fun hls(name: String, vararg extra: String): File {
        val dir = File(root, name).apply { mkdirs() }
        ffmpeg(
            "-i", reference.path, "-c", "copy", "-f", "hls", "-hls_time", "1", "-hls_list_size", "0",
            "-hls_playlist_type", "vod", *extra, "index.m3u8", workDir = dir,
        )
        return dir
    }

    fun ts() = hls("ts")
    fun fmp4() = hls("fmp4", "-hls_segment_type", "fmp4")
    fun tsByteRange() = hls("ts-range", "-hls_flags", "single_file")
    fun fmp4ByteRange() = hls("fmp4-range", "-hls_segment_type", "fmp4", "-hls_flags", "single_file")

    /** [explicitIv] = false leaves the IV out, so it is the media sequence number (starting at [startNumber]) */
    fun aes128(explicitIv: Boolean, startNumber: Int = 0): File {
        val name = "aes-$explicitIv-$startNumber"
        val dir = File(root, name).apply { mkdirs() }
        File(dir, "secret.key").writeBytes(ByteArray(16) { (it * 7 + 3).toByte() })
        val info = buildString {
            appendLine("secret.key")
            appendLine(File(dir, "secret.key").path)
            if (explicitIv) appendLine("000102030405060708090a0b0c0d0e0f")
        }
        File(root, "$name.info").writeText(info)
        return hls(
            name, "-hls_key_info_file", File(root, "$name.info").path, "-start_number", startNumber.toString(),
        )
    }

    /** two video qualities and a separate audio rendition, fMP4 */
    fun masterWithAudio(): File {
        val dir = File(root, "master").apply { mkdirs() }
        ffmpeg(
            "-i", referenceLow.path, "-i", reference.path,
            "-map", "0:v", "-map", "1:v", "-map", "1:a", "-c", "copy",
            "-f", "hls", "-hls_time", "1", "-hls_list_size", "0", "-hls_playlist_type", "vod",
            "-hls_segment_type", "fmp4", "-master_pl_name", "master.m3u8",
            "-var_stream_map", "v:0,agroup:aud,name:low v:1,agroup:aud,name:high a:0,agroup:aud,name:audio,default:yes,language:en",
            "-b:v:0", "100k", "-b:v:1", "400k", "-b:a:0", "64k",
            "-hls_segment_filename", "%v_%d.m4s", "-hls_fmp4_init_filename", "%v_init.mp4", "%v.m3u8", workDir = dir,
        )
        return dir
    }

    fun audioMd5(file: File): String = ffmpeg("-i", file.path, "-map", "0:a", "-f", "md5", "-").trim().lines().last()

    fun referenceVideoMd5() = videoMd5(reference)
    fun referenceLowVideoMd5() = videoMd5(referenceLow)

    companion object {
        val isAvailable: Boolean by lazy {
            runCatching { run(listOf("ffmpeg", "-version")).first == 0 && run(listOf("ffprobe", "-version")).first == 0 }
                .getOrDefault(false)
        }

        private fun run(command: List<String>, workDir: File? = null): Pair<Int, String> {
            val p = ProcessBuilder(command).directory(workDir).redirectErrorStream(true).start()
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor(60, TimeUnit.SECONDS)) { "timeout: $command" }
            return p.exitValue() to out
        }

        fun ffmpeg(vararg args: String, workDir: File? = null): String {
            val (code, out) = run(listOf("ffmpeg", "-y", "-nostdin", "-v", "error") + args, workDir)
            check(code == 0) { "ffmpeg failed ($code): ${args.joinToString(" ")}\n$out" }
            return out
        }

        /** md5 of all decoded video frames */
        fun videoMd5(file: File): String =
            ffmpeg("-i", file.path, "-map", "0:v", "-pix_fmt", "yuv420p", "-fps_mode", "passthrough", "-f", "md5", "-").trim().lines().last()

        /** "video,audio" style list of stream types */
        fun streamTypes(file: File): List<String> {
            val (_, out) = run(listOf("ffprobe", "-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", file.path))
            return out.lines().map { it.trim().trim(',') }.filter { it.isNotEmpty() }.distinct()
        }

        /** in seconds; [type]: v or a */
        fun startTime(file: File, type: String): Double = run(
            listOf("ffprobe", "-v", "error", "-select_streams", type, "-show_entries", "stream=start_time", "-of", "csv=p=0", file.path)
        ).second.trim().trim(',').toDouble()

        fun format(file: File): String =
            run(listOf("ffprobe", "-v", "error", "-show_entries", "format=format_name", "-of", "csv=p=0", file.path)).second.trim()

        /** empty when every frame of every stream decodes without errors */
        fun decodeErrors(file: File): String =
            run(listOf("ffmpeg", "-nostdin", "-v", "error", "-i", file.path, "-f", "null", "-")).second.trim()
    }
}
