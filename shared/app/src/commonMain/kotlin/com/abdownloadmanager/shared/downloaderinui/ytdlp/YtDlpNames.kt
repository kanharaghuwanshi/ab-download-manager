package com.abdownloadmanager.shared.downloaderinui.ytdlp

import com.abdownloadmanager.shared.util.FilenameFixer
import ir.amirab.downloader.downloaditem.ytdlp.IYtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpFormat
import ir.amirab.util.HttpUrlUtils

object YtDlpNames {
    private val videoExtensions = setOf("mp4", "mkv", "webm")
    private const val MAX_TITLE = 120

    /** pages that only yt-dlp can download from; other pages can be given to it by choosing the type */
    private val pages = listOf(
        "(.+\\.)?youtube\\.com" to "/(watch|shorts/.+|live/.+)",
        "youtu\\.be" to "/[\\w-]{6,}",
        "(.+\\.)?vimeo\\.com" to "/(.+/)?\\d+(/\\w+)?",
        "(.+\\.)?dailymotion\\.com" to "/video/.+",
        "(.+\\.)?twitch\\.tv" to "/(videos/\\d+|[^/]+/clip/.+)",
        "clips\\.twitch\\.tv" to "/.+",
        "(.+\\.)?(x|twitter)\\.com" to "/[^/]+/status/\\d+.*",
        "(.+\\.)?tiktok\\.com" to "/.+/video/\\d+",
        "(.+\\.)?instagram\\.com" to "/(reel|reels|p|tv)/.+",
        "(.+\\.)?facebook\\.com" to "/(watch|reel/.+|.+/videos/.+)",
        "(.+\\.)?soundcloud\\.com" to "/[^/]+/[^/]+",
    ).map { (host, path) -> Regex(host) to Regex("$path/?") }

    fun isVideoPage(link: String): Boolean {
        if (!HttpUrlUtils.isValidUrl(link)) return false
        val url = HttpUrlUtils.createURL(link)
        return pages.any { (host, path) -> host.matches(url.host) && path.matches(url.encodedPath) }
    }

    fun extensionOf(credentials: IYtDlpCredentials): String =
        (YtDlpFormat.parse(credentials.selectedFormat) as? YtDlpFormat.Audio)?.extension ?: "mp4"

    fun of(title: String?, credentials: IYtDlpCredentials): String {
        val base = title?.trim()?.ifBlank { null } ?: fromLink(credentials.link)
        // a title can be longer than a file name may be
        val fixed = FilenameFixer.fix(base.replace(Regex("\\s+"), " ").take(MAX_TITLE)).trim().ifBlank { "video" }
        return "$fixed.${extensionOf(credentials)}"
    }

    private fun fromLink(link: String): String = runCatching {
        val url = HttpUrlUtils.createURL(link)
        url.queryParameter("v") ?: url.pathSegments.lastOrNull { it.isNotBlank() }
    }.getOrNull() ?: "video"

    /** the name follows a change between video and audio, unless the user uses an extension of their own */
    fun withExtensionFor(name: String, credentials: IYtDlpCredentials): String {
        val isAudio = YtDlpFormat.parse(credentials.selectedFormat) is YtDlpFormat.Audio
        val wanted = extensionOf(credentials)
        val current = name.substringAfterLast('.', "").lowercase()
        val replace = if (isAudio) current in videoExtensions + YtDlpFormat.audioExtensions else current in YtDlpFormat.audioExtensions
        return if (replace && current != wanted) "${name.substringBeforeLast('.')}.$wanted" else name
    }
}
