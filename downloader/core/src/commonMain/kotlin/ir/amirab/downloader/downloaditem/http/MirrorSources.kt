package ir.amirab.downloader.downloaditem.http

import java.net.URI

/**
 * MyIDM: the links a download can fetch its bytes from: the main link and its usable mirrors.
 *
 * - Every new connection of a part asks [pick] for a link: the one with the fewest active connections,
 *   so the parts are spread over all links.
 * - A link that failed [maxFailures] times in a row rests for [restMillis]; its parts move to the others
 *   (failover). When every link rests, the one that rested longest is used anyway.
 * - Without mirrors this always returns the main link (the download item itself), as before.
 */
class MirrorSources(
    private val main: () -> IHttpDownloadCredentials,
    private val maxFailures: Int = 2,
    private val restMillis: Long = 30_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class State {
        var failuresInARow = 0
        var restUntil = 0L
    }

    private val lock = Any()

    /** usable mirror links (checked against the main link), main link not included */
    @Volatile
    var mirrors: List<String> = emptyList()
        private set

    private val states = mutableMapOf<String, State>()

    fun setMirrors(links: List<String>) {
        synchronized(lock) {
            mirrors = links.distinct().filter { it != main().link }
        }
    }

    fun allLinks(): List<String> = listOf(main().link) + mirrors

    private fun state(link: String) = states.getOrPut(link) { State() }

    /**
     * @param inUse how many connections use each link now (without the one asking)
     */
    fun pick(inUse: Map<String, Int> = emptyMap()): IHttpDownloadCredentials {
        synchronized(lock) {
            val links = allLinks()
            if (links.size == 1) {
                return credentialsOf(links.first())
            }
            val time = now()
            val resting = links.filter { state(it).restUntil > time }
            val usable = (links - resting.toSet()).ifEmpty {
                listOf(links.minBy { state(it).restUntil })
            }
            // fewest connections first; the main link wins a tie
            val chosen = usable.minBy { (inUse[it] ?: 0) * 2 + if (it == links.first()) 0 else 1 }
            return credentialsOf(chosen)
        }
    }

    fun onSuccess(link: String) {
        synchronized(lock) {
            state(link).failuresInARow = 0
        }
    }

    fun onFailure(link: String) {
        synchronized(lock) {
            if (allLinks().size == 1) return
            val s = state(link)
            s.failuresInARow++
            if (s.failuresInARow >= maxFailures) {
                s.failuresInARow = 0
                s.restUntil = now() + restMillis
            }
        }
    }

    /** the link did not answer at all: let it rest at once */
    fun markResting(link: String) {
        synchronized(lock) {
            val s = state(link)
            s.failuresInARow = 0
            s.restUntil = now() + restMillis
        }
    }

    fun isResting(link: String): Boolean = synchronized(lock) {
        (states[link]?.restUntil ?: 0) > now()
    }

    fun credentialsOf(link: String): IHttpDownloadCredentials {
        val main = main()
        if (link == main.link) return main
        return mirrorCredentials(main, link)
    }

    companion object {
        private val hostOnlyHeaders = setOf("cookie", "authorization")

        /**
         * The same request for another link. Cookies, Authorization and username/password belong to the
         * main host and are only sent when the mirror is on the same host.
         */
        fun mirrorCredentials(main: IHttpDownloadCredentials, link: String): HttpDownloadCredentials {
            val sameHost = hostOf(main.link) != null && hostOf(main.link) == hostOf(link)
            return HttpDownloadCredentials(
                link = link,
                headers = if (sameHost) main.headers else main.headers?.filterKeys { it.lowercase() !in hostOnlyHeaders },
                username = if (sameHost) main.username else null,
                password = if (sameHost) main.password else null,
                downloadPage = main.downloadPage,
                userAgent = main.userAgent,
            )
        }

        private fun hostOf(link: String): String? = runCatching { URI(link).host?.lowercase() }.getOrNull()
    }
}
