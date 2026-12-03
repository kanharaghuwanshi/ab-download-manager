package ir.amirab.downloader.downloaditem.ytdlp

/**
 * MyIDM: what to take from a page. Saved and sent as [key]; only these fixed forms are accepted, so nothing that comes
 * from outside (browser, saved file) ever becomes part of the yt-dlp command as free text.
 */
sealed interface YtDlpFormat {
    /** null = best video */
    val key: String?

    /** yt-dlp `-f` selector */
    fun selector(extension: String): String

    data object Best : YtDlpFormat {
        override val key: String? = null
        override fun selector(extension: String) =
            if (extension == "webm") "bv*[ext=webm]+ba[ext=webm]/b[ext=webm]" else "bv*+ba/b"
    }

    data class Video(val height: Int) : YtDlpFormat {
        override val key = "video:$height"
        override fun selector(extension: String): String {
            val ext = if (extension == "webm") "[ext=webm]" else ""
            // when the height is gone something smaller is taken, never something bigger than asked for
            return "bv*[height=$height]$ext+ba$ext/b[height=$height]$ext/bv*[height<$height]$ext+ba$ext/b[height<$height]$ext"
        }
    }

    data class Audio(val extension: String) : YtDlpFormat {
        override val key = "audio:$extension"
        override fun selector(extension: String) = if (this.extension == "m4a") "ba[ext=m4a]/ba/b" else "ba/b"
    }

    companion object {
        val audioExtensions = listOf("m4a", "mp3")

        fun parse(key: String?): YtDlpFormat {
            val value = key?.substringAfter(':', "").orEmpty()
            return when (key?.substringBefore(':')) {
                "video" -> value.takeIf { it.length <= 5 }?.toIntOrNull()?.takeIf { it > 0 }?.let(::Video)
                "audio" -> value.takeIf { it in audioExtensions }?.let(::Audio)
                else -> null
            } ?: Best
        }
    }
}
