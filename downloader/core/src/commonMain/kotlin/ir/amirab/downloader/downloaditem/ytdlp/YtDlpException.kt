package ir.amirab.downloader.downloaditem.ytdlp

import ir.amirab.downloader.exception.DownloadValidationException
import java.io.IOException

/** problems that do not get better by trying again */
sealed class YtDlpException(message: String) : DownloadValidationException(message) {
    override fun isCritical() = true

    class NotAvailable(details: String? = null) : YtDlpException(
        "yt-dlp was not found and could not be downloaded" + details?.let { " ($it)" }.orEmpty() +
                ". Put yt-dlp.exe into the app's system/tools folder and try again."
    )

    class Drm : YtDlpException("This video is protected by DRM, it is not supported.")
    class Live : YtDlpException("Live streams and upcoming videos are not supported.")
    class Playlist : YtDlpException("This page is a playlist or channel. Open a single video and use its link.")
    class FFmpegMissing : YtDlpException(
        "FFmpeg is required for this download, but it was not found. Install FFmpeg (or put ffmpeg.exe into the app's " +
                "system/tools folder) and resume."
    )

    class Failed(message: String) : YtDlpException(message)
}

/** server or site trouble, worth a few more tries */
class YtDlpTemporaryException(message: String) : Exception(message)

/** no connection, [ir.amirab.downloader.downloaditem.DownloadRetryPolicy] waits for the network */
class YtDlpNetworkException(message: String) : IOException(message)

object YtDlpErrors {
    private val network = listOf(
        "getaddrinfo failed", "name or service not known", "temporary failure in name resolution", "failed to resolve",
        "timed out", "connection refused", "connection reset", "connection aborted", "remote end closed connection",
        "network is unreachable", "forcibly closed", "incompleteread", "eof occurred", "no route to host",
        "unable to connect to proxy", "winerror 100",
    )
    private val temporary = listOf("http error 403", "http error 408", "http error 429", "http error 5", "bytes read")

    /** [stderr] of a yt-dlp that failed */
    fun of(stderr: String, exitCode: Int): Exception {
        val lines = stderr.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("ABDM|") }.toList()
        val message = (lines.lastOrNull { it.startsWith("ERROR:") } ?: lines.lastOrNull { !it.startsWith("WARNING:") })
            ?.removePrefix("ERROR:")?.trim()
            ?.substringBefore("; please report this issue")
            ?.take(600)
            ?: "yt-dlp stopped with exit code $exitCode"
        val lower = message.lowercase()
        return when {
            "drm" in lower && "protect" in lower -> YtDlpException.Drm()
            // the page itself is refused; a refused media link may only be too old, a new run gets a new one
            "unable to download webpage: http error 403" in lower -> YtDlpException.Failed(message)
            temporary.any { it in lower } -> YtDlpTemporaryException(message)
            "certificate" in lower -> YtDlpException.Failed(message)
            network.any { it in lower } -> YtDlpNetworkException(message)
            else -> YtDlpException.Failed(message)
        }
    }
}
