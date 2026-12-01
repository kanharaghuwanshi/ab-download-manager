package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadRetryPolicy
import ir.amirab.downloader.downloaditem.DownloadRetryPolicy.Decision
import ir.amirab.downloader.exception.DestinationWriteException
import ir.amirab.downloader.exception.UnSuccessfulResponseException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DownloadRetryPolicyTest {
    private fun wrapped(e: Throwable) = Exception("part has too many errors", e)

    @Test
    fun transportErrorsCountAsNetworkErrors() {
        listOf(
            ConnectException("Connection refused"),
            UnknownHostException("example.com"),
            SocketTimeoutException("connect timed out"),
            InterruptedIOException("timeout"),
            EOFException("\\n not found"),
            ProtocolException("unexpected end of stream"),
            IOException("unexpected end of stream on http://x/..."),
            SSLException("Connection reset"),
            SSLHandshakeException("Remote host terminated the handshake"),
        ).forEach {
            assertTrue(DownloadRetryPolicy.isNetworkError(it), "$it")
            assertTrue(DownloadRetryPolicy.isNetworkError(wrapped(it)), "wrapped $it")
        }
    }

    @Test
    fun nonTransportErrorsAreNotNetworkErrors() {
        listOf(
            UnSuccessfulResponseException(503, "Service Unavailable"),
            DestinationWriteException(IOException("There is not enough space on the disk")),
            SSLHandshakeException("PKIX path building failed").apply { initCause(CertificateException("bad cert")) },
            IllegalStateException("bug"),
        ).forEach {
            assertFalse(DownloadRetryPolicy.isNetworkError(it), "$it")
            assertFalse(DownloadRetryPolicy.isNetworkError(wrapped(it)), "wrapped $it")
        }
    }

    @Test
    fun networkErrorsRetryForeverWithCappedBackoff() {
        val delays = (1..12).map {
            val d = DownloadRetryPolicy.decide(ConnectException(), it, maxRetries = 3, isFirstAttempt = false, retryNetworkErrorsIndefinitely = true)
            assertIs<Decision.RetryAfter>(d).delayMs
        }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 15_000L, 15_000L), delays.take(5))
        assertTrue(delays.all { it <= DownloadRetryPolicy.MAX_DELAY_MS })
    }

    @Test
    fun networkErrorsAreLimitedWhenIndefiniteRetryIsOff() {
        val d = DownloadRetryPolicy.decide(ConnectException(), 5, maxRetries = 3, isFirstAttempt = false, retryNetworkErrorsIndefinitely = false)
        assertEquals(Decision.GiveUp, d)
    }

    @Test
    fun serverErrorsAreRetriedUpToTheLimit() {
        val e = UnSuccessfulResponseException(503, "Service Unavailable")
        assertIs<Decision.RetryAfter>(DownloadRetryPolicy.decide(e, 1, 3, isFirstAttempt = true, retryNetworkErrorsIndefinitely = true))
        assertIs<Decision.RetryAfter>(DownloadRetryPolicy.decide(e, 3, 3, isFirstAttempt = false, retryNetworkErrorsIndefinitely = true))
        assertEquals(Decision.GiveUp, DownloadRetryPolicy.decide(e, 4, 3, isFirstAttempt = false, retryNetworkErrorsIndefinitely = true))
    }

    @Test
    fun clientErrorOnFirstAttemptGivesUpAtOnce() {
        val e = UnSuccessfulResponseException(404, "Not Found")
        assertEquals(Decision.GiveUp, DownloadRetryPolicy.decide(e, 1, 3, isFirstAttempt = true, retryNetworkErrorsIndefinitely = true))
        // 429 is a "slow down", not a dead link
        val tooMany = UnSuccessfulResponseException(429, "Too Many Requests")
        assertIs<Decision.RetryAfter>(DownloadRetryPolicy.decide(tooMany, 1, 3, isFirstAttempt = true, retryNetworkErrorsIndefinitely = true))
    }
}
