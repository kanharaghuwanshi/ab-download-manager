package com.abdownloadmanager.integration.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RemoteAccessTest {
    @Test
    fun onlyLocalNetworkClients() {
        listOf(
            "127.0.0.1", "192.168.1.20", "10.0.0.5", "172.16.0.1", "172.31.255.254", "169.254.3.4",
            "100.64.0.1", "100.127.255.255", "::1", "fe80::1", "fd12:3456::1", "[fe80::1%11]", "0:0:0:0:0:ffff:c0a8:0101",
        ).forEach { assertTrue(RemoteAccess.isLocalClient(it), it) }
        listOf(
            "8.8.8.8", "172.32.0.1", "100.128.0.1", "1.1.1.1", "2001:4860:4860::8888", "localhost", "example.com", "", "abc",
        ).forEach { assertFalse(RemoteAccess.isLocalClient(it), it) }
    }

    @Test
    fun tokens() {
        val a = RemoteAccess.newToken()
        assertEquals(43, a.length)
        assertTrue(a.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertNotEquals(a, RemoteAccess.newToken())
        assertTrue(RemoteAccess.tokenMatches(a, a))
        assertFalse(RemoteAccess.tokenMatches(a, a + "x"))
        assertFalse(RemoteAccess.tokenMatches(a, null))
        assertFalse(RemoteAccess.tokenMatches("", ""))
    }

    @Test
    fun limiterWindow() {
        var now = 0L
        val limiter = FailedAuthLimiter(maxFailures = 3, windowMillis = 1000, clock = { now })
        repeat(2) { limiter.recordFailure("a") }
        assertFalse(limiter.isBlocked("a"))
        limiter.recordFailure("a")
        assertTrue(limiter.isBlocked("a"))
        assertFalse(limiter.isBlocked("b"))
        now = 1000
        assertFalse(limiter.isBlocked("a"))
    }
}
