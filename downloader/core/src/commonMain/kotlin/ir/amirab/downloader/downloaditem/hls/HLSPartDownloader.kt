package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.exception.ServerPartIsNotTheSameAsWeExpectException
import ir.amirab.downloader.part.MediaSegment
import ir.amirab.downloader.part.PartDownloader
import ir.amirab.util.HttpUrlUtils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import ir.amirab.downloader.utils.speedlimiter.SpeedLimiter
import kotlin.coroutines.cancellation.CancellationException

class HLSPartDownloader(
    part: MediaSegment,
    getDestWriter: () -> DestWriter,
    private val credentials: IHLSCredentials,
    private val keyStore: HLSKeyStore,
    private val client: HttpDownloaderClient,
    private val speedLimiters: List<SpeedLimiter>,
) : PartDownloader<
        MediaSegment
        >(
    part = part,
    getDestWriter = getDestWriter,
) {
    override fun howMuchCanRead(maxAllowed: Long): Long {
        return maxAllowed
    }

    override suspend fun connectAndVerify(): Connection<HttpResponseInfo> {
        val fullLink = part.link
            .takeIf { HttpUrlUtils.isValidUrl(it) }
            ?.let(HttpUrlUtils::createURL)
            ?: HttpUrlUtils.createURL(credentials.link).resolve(part.link)
        requireNotNull(fullLink) {
            "link is incorrect! ${part.link}"
        }
        val connect = client.connect(
            HLSRequests.forLink(credentials, fullLink.toString()),
            part.rangeStart, part.rangeLength?.let { (part.rangeStart ?: 0L) + it - 1 },
        )
        if (stop || !currentCoroutineContext().isActive) {
            connect.close()
            throw CancellationException()
        }
        // MyIDM: this used to be reported as a cancellation, so a failed segment was never retried
        connect.responseInfo.unsuccessFullException?.let {
            connect.close()
            throw it
        }
        val expectedLength = part.rangeLength
        if (expectedLength != null && (!connect.responseInfo.isPartial || connect.responseInfo.contentLength != expectedLength)) {
            connect.close()
            throw ServerPartIsNotTheSameAsWeExpectException(
                start = part.rangeStart ?: 0L,
                end = part.rangeStart?.plus(expectedLength - 1),
                expectedLength = expectedLength,
                actualLength = connect.responseInfo.contentLength,
            )
        }
        part.length = connect.responseInfo.contentLength
        return connect.let {
            it.copy(
                source = keyStore.decrypt(
                    part,
                    speedLimiters.fold(it.source) { acc, thr ->
                        thr.source(acc)
                    }
                )
            )
        }

    }

    override fun onCanceled(e: Throwable) {
        if (!part.isCompleted) {
            // we should restart failed parts
            part.resetCurrent()
        }
        super.onCanceled(e)
    }

    override fun onFinish() {
        part.isCompleted = true
        super.onFinish()
    }
}
