package ir.amirab.downloader

import ir.amirab.util.UrlPattern
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** MyIDM: category rules by link (the matcher lives in shared:utils, which has no tests of its own) */
class UrlPatternTest {
    @Test
    fun hostNames() {
        assertTrue(UrlPattern.matches("example.com", "https://example.com/a.zip"))
        assertTrue(UrlPattern.matches("example.com", "https://dl.cdn.Example.com/a.zip"))
        assertFalse(UrlPattern.matches("x.com", "https://netflix.com/a.zip"))
        assertFalse(UrlPattern.matches("example.com", "https://evil.org/?u=example.com"))
        assertFalse(UrlPattern.matches("example.com", "not a link"))
    }

    @Test
    fun wildcardsAsBefore() {
        assertTrue(UrlPattern.matches("*.example.com/files/*", "https://dl.example.com/files/a.zip"))
        assertTrue(UrlPattern.matches("github", "https://github.com/a/b/releases"))
        assertFalse(UrlPattern.matches("*.example.com/files/*", "https://dl.example.com/other/a.zip"))
    }
}
