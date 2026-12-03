package ir.amirab.downloader.downloaditem.ytdlp

import arrow.core.Option
import arrow.core.getOrElse
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.util.HttpUrlUtils
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

interface IYtDlpCredentials : IDownloadCredentials {
    /** [YtDlpFormat.key] */
    val selectedFormat: String?
}

@Serializable
@SerialName("ytdlp")
data class YtDlpCredentials(
    override val link: String,
    override val downloadPage: String? = null,
    override val selectedFormat: String? = null,
) : IYtDlpCredentials {
    override fun copy(link: Option<String>, downloadPage: Option<String?>): IDownloadCredentials = copy(
        link = link.getOrElse { this.link },
        downloadPage = downloadPage.getOrElse { this.downloadPage },
    )

    override fun validateCredentials() {
        require(HttpUrlUtils.isValidUrl(link)) { "only http(s) links are supported" }
    }

    companion object {
        fun from(credentials: IYtDlpCredentials): YtDlpCredentials =
            credentials as? YtDlpCredentials
                ?: YtDlpCredentials(credentials.link, credentials.downloadPage, credentials.selectedFormat)
    }
}
