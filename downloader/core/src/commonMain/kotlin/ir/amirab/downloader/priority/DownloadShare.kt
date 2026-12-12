package ir.amirab.downloader.priority

/**
 * MyIDM (D-044): how much of the bandwidth a download should get compared with the others. On a full line every connection
 * gets about the same part, so the number of connections decides; the rest of the bandwidth is never left unused.
 */
sealed interface DownloadShare {
    /** [chosenByUser] is the count set for this download, [default] the one of the settings */
    fun connections(default: Int, chosenByUser: Int?): Int

    /** 0 = no limit */
    val torrentBytesPerSecond: Long get() = 0

    data object Normal : DownloadShare {
        override fun connections(default: Int, chosenByUser: Int?) = chosenByUser ?: default
    }

    /** the first one of the priority list */
    data object Boosted : DownloadShare {
        // a count the user has set for this download is respected, the server may not accept more
        override fun connections(default: Int, chosenByUser: Int?) =
            chosenByUser ?: maxOf(default, (default * 2).coerceIn(MinBoost, MaxBoost))

        private const val MinBoost = 16
        private const val MaxBoost = 32
    }

    /** goes on slowly while another one has priority */
    data class Background(
        val maxConnections: Int,
        override val torrentBytesPerSecond: Long = 0,
    ) : DownloadShare {
        override fun connections(default: Int, chosenByUser: Int?) =
            minOf(chosenByUser ?: default, maxConnections).coerceAtLeast(1)
    }
}
