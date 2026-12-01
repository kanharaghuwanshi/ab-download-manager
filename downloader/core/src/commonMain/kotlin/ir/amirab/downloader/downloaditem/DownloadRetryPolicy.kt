package ir.amirab.downloader.downloaditem

import ir.amirab.downloader.exception.UnSuccessfulResponseException
import ir.amirab.downloader.utils.ExceptionUtils

/**
 * MyIDM: decides whether a failed download job retries, and after how long.
 *
 * - Network errors (connection refused, DNS failure, timeouts, reset) are retried with exponential backoff
 *   and, when [retryNetworkErrorsIndefinitely] is on, never give up: the download waits for the network to
 *   come back, like IDM does.
 * - Transient server answers (408, 429, 5xx) and other I/O errors are retried with backoff up to `maxRetries`.
 * - Client errors (other 4xx, e.g. 403/404/410) on the very first attempt stop at once, so a dead link is
 *   reported immediately instead of after a retry cycle (the behaviour upstream had for all first failures).
 *
 * [consecutiveFailures] counts failures since the last progress, starting at 1 for the failure being judged.
 */
object DownloadRetryPolicy {
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    sealed interface Decision {
        data class RetryAfter(val delayMs: Long) : Decision
        data object GiveUp : Decision
    }

    fun decide(
        error: Throwable,
        consecutiveFailures: Int,
        maxRetries: Int,
        isFirstAttempt: Boolean,
        retryNetworkErrorsIndefinitely: Boolean,
    ): Decision {
        val retriedCount = (consecutiveFailures - 1).coerceAtLeast(0)
        if (isFirstAttempt && retriedCount == 0 && isClientError(error)) {
            return Decision.GiveUp
        }
        if (retryNetworkErrorsIndefinitely && isNetworkError(error)) {
            return Decision.RetryAfter(backoffDelay(retriedCount))
        }
        return if (retriedCount < maxRetries) {
            Decision.RetryAfter(backoffDelay(retriedCount))
        } else {
            Decision.GiveUp
        }
    }

    fun backoffDelay(retriedCount: Int): Long {
        val shift = retriedCount.coerceIn(0, 10)
        return (BASE_DELAY_MS shl shift).coerceAtMost(MAX_DELAY_MS)
    }

    fun isNetworkError(error: Throwable): Boolean = causes(error).any { ExceptionUtils.isNetworkError(it) }

    fun isClientError(error: Throwable): Boolean = responseCode(error)?.let {
        it in 400..499 && it != 408 && it != 429
    } ?: false

    private fun responseCode(error: Throwable): Int? =
        causes(error).firstNotNullOfOrNull { (it as? UnSuccessfulResponseException)?.code }

    private fun causes(error: Throwable): Sequence<Throwable> = generateSequence(error) { it.cause }.take(8)
}
