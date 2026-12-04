package ir.amirab.util

/**
 * MyIDM: a pattern for links (categories). A plain host name (`example.com`) means that host and its sub domains, and not
 * some text anywhere in the link (`x.com` would match `netflix.com/...`). Everything else is a [wildcardMatch].
 */
object UrlPattern {
    private val hostName = Regex("""[a-z0-9-]+(\.[a-z0-9-]+)+""", RegexOption.IGNORE_CASE)

    fun matches(pattern: String, url: String): Boolean {
        val trimmed = pattern.trim()
        if (hostName.matches(trimmed)) {
            val host = runCatching { HttpUrlUtils.createURL(url).host }.getOrNull() ?: return false
            return host.equals(trimmed, ignoreCase = true) || host.endsWith(".$trimmed", ignoreCase = true)
        }
        return wildcardMatch(trimmed, url)
    }
}
