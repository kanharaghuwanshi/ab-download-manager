package com.abdownloadmanager.integration.remote

import kotlinx.serialization.Serializable

/** MyIDM: what the phone page gets from `GET /api/state` (D-036). */
@Serializable
data class RemoteState(
    val downloads: List<RemoteDownload>,
    val queues: List<RemoteQueue>,
    val speedLimit: RemoteSpeedLimit,
    /** bytes per second of all downloads together */
    val totalSpeed: Long,
)

@Serializable
data class RemoteDownload(
    val id: Long,
    val name: String,
    /** one of [RemoteDownloadStatus] */
    val status: String,
    /** -1 = not known yet */
    val size: Long,
    val downloaded: Long,
    val percent: Int?,
    /** bytes per second, 0 when not running */
    val speed: Long,
    val remainingSeconds: Long?,
    val canPause: Boolean,
    val canResume: Boolean,
    val dateAdded: Long,
    val completeTime: Long,
)

object RemoteDownloadStatus {
    const val Downloading = "downloading"
    const val Waiting = "waiting"
    const val Retrying = "retrying"
    const val Paused = "paused"
    const val Error = "error"
    const val Added = "added"
    const val Completed = "completed"
}

@Serializable
data class RemoteQueue(
    val id: Long,
    val name: String,
    val active: Boolean,
    val items: Int,
)

@Serializable
data class RemoteSpeedLimit(
    /** one of [RemoteSpeedLimitMode] */
    val mode: String,
    /** bytes per second used when the limit is on */
    val bytesPerSecond: Long,
)

object RemoteSpeedLimitMode {
    const val Off = "off"
    const val On = "on"
    const val WhenBusy = "whenBusy"
    val all = setOf(Off, On, WhenBusy)
}

@Serializable
data class RemoteAddRequest(
    /** one or more links, separated by white space or new lines */
    val links: String,
    /** true: start now; false: add to the main queue without starting */
    val start: Boolean = true,
)

@Serializable
data class RemoteAddResult(
    /** links that are in the download list now */
    val added: Int,
    /** text parts that are not a link any downloader supports */
    val ignored: Int,
    /**
     * links the app could not add by itself (already in the list, name or folder problem, slow server): their add
     * window is open on the PC
     */
    val waitingOnPc: Int = 0,
)

@Serializable
data class RemoteError(val error: String)
