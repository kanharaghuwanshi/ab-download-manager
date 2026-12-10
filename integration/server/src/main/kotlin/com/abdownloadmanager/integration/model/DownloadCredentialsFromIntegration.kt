package com.abdownloadmanager.integration.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
sealed interface IDownloadCredentialsFromIntegration {
    val link: String
    val downloadPage: String?

    val suggestedName: String?
}

@SerialName("http")
@Serializable
data class HttpDownloadCredentialsFromIntegration(
    override val link: String,
    val headers: Map<String, String>? = null,
    override val downloadPage: String? = null,
    override val suggestedName: String? = null,
) : IDownloadCredentialsFromIntegration

@SerialName("hls")
@Serializable
data class HLSDownloadCredentialsFromIntegration(
    override val link: String,
    val headers: Map<String, String>? = null,
    override val downloadPage: String? = null,
    override val suggestedName: String? = null,
    // MyIDM: link of the chosen variant when [link] is a master playlist, its id when it is a DASH manifest
    val selectedVariant: String? = null,
    // MyIDM: link -> text of the playlists that the browser has loaded
    val playlists: Map<String, String>? = null,
) : IDownloadCredentialsFromIntegration

// MyIDM: a page whose video is downloaded with yt-dlp
@SerialName("ytdlp")
@Serializable
data class YtDlpCredentialsFromIntegration(
    override val link: String,
    override val downloadPage: String? = null,
    override val suggestedName: String? = null,
    val selectedFormat: String? = null,
) : IDownloadCredentialsFromIntegration

// MyIDM: a magnet link or a .torrent file (web link or a file on this computer)
@SerialName("torrent")
@Serializable
data class TorrentCredentialsFromIntegration(
    override val link: String,
    override val downloadPage: String? = null,
    override val suggestedName: String? = null,
) : IDownloadCredentialsFromIntegration

@Serializable
data class AddDownloadOptionsFromIntegration(
    val silentAdd: Boolean = false,
    val silentStart: Boolean = false,
    // MyIDM: the user clicked a download button that the extension put on a page item (D-040)
    val fromPageButton: Boolean = false,
)

@Serializable
data class AddDownloadsFromIntegration(
    val items: List<IDownloadCredentialsFromIntegration>,
    val options: AddDownloadOptionsFromIntegration = AddDownloadOptionsFromIntegration()
) {
    companion object {
        fun createFromRequest(json: Json, jsonData: String): AddDownloadsFromIntegration {
            return try {
                json.decodeFromString<AddDownloadsFromIntegration>(jsonData)
            } catch (_: SerializationException) {
                // TODO Remove this after a while
                AddDownloadsFromIntegration(
                    items = json.decodeFromString<List<HttpDownloadCredentialsFromIntegration>>(jsonData),
                    AddDownloadOptionsFromIntegration(
                        silentAdd = false,
                        silentStart = false,
                    )
                )
            }
        }
    }
}
