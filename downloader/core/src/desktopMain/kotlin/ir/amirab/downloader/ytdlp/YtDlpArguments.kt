package ir.amirab.downloader.ytdlp

import ir.amirab.downloader.downloaditem.ytdlp.YtDlpFormat
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpRequest
import java.io.File

/**
 * MyIDM: command lines for yt-dlp. The user's own yt-dlp configuration and plugins are ignored, so a download always does
 * what the app shows, and the link is always the last argument after `--` (it can never be read as an option).
 */
internal object YtDlpArguments {
    const val MARK = "ABDM|"
    const val BREAK_MATCH_EXIT_CODE = 101

    private fun common(cacheFolder: File, jsRuntime: File?): List<String> = buildList {
        addAll(listOf("--ignore-config", "--no-update", "--no-plugin-dirs", "--no-remote-components"))
        add("--no-js-runtimes")
        jsRuntime?.let { addAll(listOf("--js-runtimes", "${it.nameWithoutExtension.lowercase()}:${it.path}")) }
        addAll(listOf("--color", "never", "--encoding", "utf-8", "--no-playlist", "--cache-dir", cacheFolder.path))
        addAll(listOf("--socket-timeout", "20"))
    }

    // -J of a whole channel would take minutes: a playlist is only looked at far enough to be refused
    fun info(link: String, cacheFolder: File, jsRuntime: File?): List<String> =
        common(cacheFolder, jsRuntime) + listOf("--flat-playlist", "--playlist-items", "1", "-J", "--", link)

    fun download(request: YtDlpRequest, cacheFolder: File, jsRuntime: File?, ffmpeg: File): List<String> = buildList {
        addAll(common(cacheFolder, jsRuntime))
        // a missing fragment would be skipped silently by default
        add("--abort-on-unavailable-fragments")
        // the fragments are needed to continue safely, see ExternalYtDlp.rollBack
        addAll(listOf("--continue", "--keep-fragments", "--no-mtime", "--retries", "5", "--fragment-retries", "10"))
        addAll(listOf("--concurrent-fragments", request.fragmentConnections.toString()))
        if (request.bytesPerSecond > 0) addAll(listOf("--limit-rate", request.bytesPerSecond.toString()))
        addAll(listOf("--break-match-filters", "!is_live & !playlist_index", "--playlist-items", "1"))
        addAll(listOf("--quiet", "--progress", "--newline", "--no-simulate", "--progress-delta", "0.25"))
        addAll(
            listOf(
                "--progress-template",
                "download:${MARK}P|%(info.format_id)s|%(progress.status)s|%(progress.downloaded_bytes)s|" +
                        "%(progress.total_bytes)s|%(progress.total_bytes_estimate)s",
                "--progress-template", "postprocess:${MARK}M|%(progress.status)s",
                "--print", "before_dl:${MARK}I|%(requested_formats.:.{format_id,filesize,filesize_approx})j",
                "--print", "after_move:${MARK}F|%(filepath)s",
            )
        )
        addAll(listOf("--ffmpeg-location", ffmpeg.path))
        addAll(format(request))
        // the format is part of the name: partial files of another format are never continued
        addAll(listOf("-o", File(request.folder.escaped(), "media.%(format_id)s.%(ext)s").path, "--", request.link))
    }

    private fun format(request: YtDlpRequest): List<String> = buildList {
        val format = request.format
        addAll(listOf("-f", format.selector(request.extension)))
        when {
            format is YtDlpFormat.Audio -> {
                addAll(listOf("-S", "channels:2,abr", "--extract-audio", "--audio-format", format.extension))
                if (format.extension == "mp3") addAll(listOf("--audio-quality", "2"))
            }

            request.extension == "webm" -> addAll(listOf("-S", "res,fps", "--merge-output-format", "webm"))
            request.extension == "mkv" -> addAll(listOf("-S", "res,fps", "--merge-output-format", "mkv", "--remux-video", "mkv"))
            // plays everywhere: H.264 and stereo AAC when the quality exists like that
            else -> addAll(
                listOf(
                    "-S", "res,fps,vcodec:h264,channels:2,acodec:aac",
                    "--merge-output-format", "mp4", "--remux-video", "mp4",
                )
            )
        }
    }

    private fun File.escaped() = File(path.replace("%", "%%"))
}
