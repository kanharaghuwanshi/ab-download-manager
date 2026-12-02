package ir.amirab.downloader.media

import ir.amirab.downloader.exception.DownloadValidationException
import java.io.File

/** [timeOffset]: seconds on the file's timeline that belong to the start of the output */
data class MediaTrack(val file: File, val timeOffset: Double = 0.0)

/**
 * MyIDM: puts downloaded media tracks (video, separate audio...) into one file without re-encoding.
 */
interface MediaMuxer {
    fun isAvailable(): Boolean

    /**
     * [tracks]: one file per track, the main (video) track first.
     * Blocking; interrupting the thread stops it. Throws when no valid output could be written.
     */
    fun mux(tracks: List<MediaTrack>, output: File)
}

class MuxerNotAvailableException : DownloadValidationException(
    "FFmpeg is required to merge the video and audio of this stream, but it was not found. " +
            "Install FFmpeg (or put ffmpeg.exe into the app's system/tools folder) and resume this download; " +
            "nothing has to be downloaded again."
) {
    override fun isCritical() = true
}

class MuxFailedException(details: String) : DownloadValidationException(
    "FFmpeg could not write the media file (another file extension, like .mkv, may help): $details"
) {
    override fun isCritical() = true
}
