package ir.amirab.downloader.downloaditem.torrent

import arrow.core.Option
import arrow.core.getOrElse
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.util.HttpUrlUtils
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.net.URI

interface ITorrentCredentials : IDownloadCredentials {
    /** indexes of [TorrentFile]s to download, null = all of them */
    val selectedFiles: List<Int>?
}

@Serializable
@SerialName("torrent")
data class TorrentCredentials(
    override val link: String,
    override val downloadPage: String? = null,
    override val selectedFiles: List<Int>? = null,
) : ITorrentCredentials {
    override fun copy(link: Option<String>, downloadPage: Option<String?>): IDownloadCredentials = copy(
        link = link.getOrElse { this.link },
        downloadPage = downloadPage.getOrElse { this.downloadPage },
    )

    override fun validateCredentials() = TorrentLinks.validate(link)

    companion object {
        fun from(credentials: ITorrentCredentials): TorrentCredentials =
            credentials as? TorrentCredentials
                ?: TorrentCredentials(credentials.link, credentials.downloadPage, credentials.selectedFiles)
    }
}

/** MyIDM: the links a torrent can come from: a magnet link, a `.torrent` on a web server or on this computer */
object TorrentLinks {
    fun localFile(link: String): File? {
        val text = link.trim()
        val file = when {
            text.startsWith("file:", ignoreCase = true) -> runCatching { File(URI(text)) }.getOrNull()
            else -> File(text).takeIf { it.isAbsolute }
        }
        return file?.takeIf { it.name.endsWith(".torrent", ignoreCase = true) }
    }

    fun isTorrentFileUrl(link: String) = HttpUrlUtils.isValidUrl(link) &&
            runCatching { HttpUrlUtils.createURL(link).encodedPath.endsWith(".torrent", ignoreCase = true) }.getOrDefault(false)

    /** links that only a torrent can be made of */
    fun isTorrentLink(link: String) = MagnetLink.parse(link) != null || localFile(link) != null || isTorrentFileUrl(link)

    fun validate(link: String) {
        require(MagnetLink.parse(link) != null || localFile(link) != null || HttpUrlUtils.isValidUrl(link)) {
            "only magnet links and links to .torrent files are supported"
        }
    }
}
