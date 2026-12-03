package ir.amirab.downloader.downloaditem.ytdlp

import java.io.File

/** one downloaded track; [total] null = unknown */
data class YtDlpTrackProgress(val formatId: String, val downloaded: Long, val total: Long?)

sealed interface YtDlpEvent {
    /** the tracks that are going to be downloaded */
    data class Started(val tracks: List<YtDlpTrackProgress>) : YtDlpEvent
    data class Progress(val track: YtDlpTrackProgress) : YtDlpEvent

    /** everything is downloaded, the tracks are merged or converted */
    data object PostProcessing : YtDlpEvent
}

/**
 * [extension]: of the file the user wants.
 * [folder]: for this download only; partial files stay there for the next run.
 * [bytesPerSecond]: 0 = no limit.
 */
data class YtDlpRequest(
    val link: String,
    val format: YtDlpFormat,
    val extension: String,
    val folder: File,
    val bytesPerSecond: Long,
    val fragmentConnections: Int,
)

/** MyIDM: yt-dlp as an external process. Cancelling the coroutine ends the process and everything it has started. */
interface YtDlpTool {
    suspend fun info(link: String): YtDlpInfo

    /** @return the finished file inside [YtDlpRequest.folder] */
    suspend fun download(request: YtDlpRequest, onEvent: (YtDlpEvent) -> Unit): File

    /** ends what a previous run of the app (crashed, killed) has left running for this folder */
    fun endLeftOver(folder: File)
}
