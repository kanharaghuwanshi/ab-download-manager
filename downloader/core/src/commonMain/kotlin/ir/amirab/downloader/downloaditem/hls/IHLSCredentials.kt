package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials

interface IHLSCredentials : IHttpBasedDownloadCredentials {
    // MyIDM: choices in a master playlist (absolute links), null = best video / default audio
    val selectedVariant: String?
    val selectedAudio: String?

    // MyIDM: link -> text of playlists the browser has already loaded; used when the link does not work (any more)
    val capturedPlaylists: Map<String, String>?
}
