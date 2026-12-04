package com.abdownloadmanager.desktop.linkrefresh

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pagemanager.NotificationSender
import com.abdownloadmanager.shared.ui.widget.NotificationType
import com.abdownloadmanager.shared.util.DownloadSystem
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.util.URLOpener
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URLDecoder
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * "Refresh link" like IDM's "refresh download address":
 * the user picks an unfinished HTTP download, we open its download page, and the next download the browser
 * sends us for the same file gives that item its new link (and cookies) instead of becoming a new download.
 *
 * A captured download belongs to a waiting item when it has the same file name, or when only one item is
 * waiting. Before the link is used, it is probed: a different size means a different file, so it is
 * added as a normal download instead (the item keeps its old link).
 */
class LinkRefreshManager(
    private val scope: CoroutineScope,
    private val downloadSystem: DownloadSystem,
    private val client: HttpDownloaderClient,
    private val notificationSender: () -> NotificationSender,
    private val openUrl: (String) -> Unit = URLOpener::openUrl,
    private val waitTime: Duration = 3.minutes,
) {
    data class Waiting(
        val id: Long,
        val name: String,
        val contentLength: Long,
    )

    private val _waiting = MutableStateFlow<Map<Long, Waiting>>(emptyMap())
    val waiting: StateFlow<Map<Long, Waiting>> = _waiting.asStateFlow()

    private val timeouts = mutableMapOf<Long, Job>()
    private val takeLock = Mutex()

    sealed interface StartResult {
        data object Waiting : StartResult
        data object NotSupported : StartResult
        data object NotFound : StartResult
    }

    suspend fun startRefresh(id: Long): StartResult {
        val item = downloadSystem.getDownloadItemById(id) ?: return StartResult.NotFound
        if (item !is HttpDownloadItem) {
            notify(
                id, Res.string.refresh_link_failed_title.asStringSource(),
                Res.string.refresh_link_only_http.asStringSource(), NotificationType.Warning,
            )
            return StartResult.NotSupported
        }
        // the old link is dead anyway; a running download would only keep failing
        if (downloadSystem.isDownloadActive(id)) {
            downloadSystem.manualPause(id)
        }
        _waiting.update { it + (id to Waiting(id, item.name, item.contentLength)) }
        synchronized(timeouts) {
            timeouts.remove(id)?.cancel()
            timeouts[id] = scope.launch {
                delay(waitTime)
                if (stopWaiting(id)) {
                    notify(
                        id,
                        Res.string.refresh_link_failed_title.asStringSource(),
                        Res.string.refresh_link_timeout.asStringSourceWithARgs(
                            Res.string.refresh_link_timeout_createArgs(name = item.name)
                        ),
                        NotificationType.Warning,
                    )
                }
            }
        }
        notify(
            id,
            Res.string.refresh_link_waiting_title.asStringSource(),
            Res.string.refresh_link_waiting_description.asStringSourceWithARgs(
                Res.string.refresh_link_waiting_description_createArgs(name = item.name)
            ),
            NotificationType.Info,
        )
        item.downloadPage
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?.let { runCatching { openUrl(it) } }
        return StartResult.Waiting
    }

    /** @return true when [id] was waiting */
    fun stopWaiting(id: Long): Boolean {
        synchronized(timeouts) { timeouts.remove(id)?.cancel() }
        var removed = false
        _waiting.update {
            removed = it.containsKey(id)
            it - id
        }
        return removed
    }

    /**
     * Called for every download the browser sends.
     * @return true when it was used as the new link of a waiting item (and must not be added)
     */
    suspend fun tryTake(credentials: HttpDownloadCredentials, suggestedName: String?): Boolean {
        if (_waiting.value.isEmpty()) return false
        return takeLock.withLock {
            val target = pickTarget(_waiting.value.values, credentials.link, suggestedName) ?: return@withLock false
            val response = try {
                client.test(credentials)
            } catch (e: Exception) {
                // a link we can't even probe is no better than the old one: let the user see it as a new download
                return@withLock false
            }
            if (!response.isSuccessFul || response.isWebPage) {
                return@withLock false
            }
            val newLength = response.totalLength ?: -1
            if (target.contentLength > 0 && newLength != target.contentLength) {
                notify(
                    target.id,
                    Res.string.refresh_link_size_mismatch_title.asStringSource(),
                    Res.string.refresh_link_size_mismatch_description.asStringSourceWithARgs(
                        Res.string.refresh_link_size_mismatch_description_createArgs(
                            name = target.name,
                            newSize = newLength.toString(),
                            size = target.contentLength.toString(),
                        )
                    ),
                    NotificationType.Warning,
                    // own tag: the "Link refreshed" of the right file must not replace this warning
                    kind = "otherFile",
                )
                return@withLock false
            }
            stopWaiting(target.id)
            downloadSystem.editDownload(
                id = target.id,
                applyUpdate = { item ->
                    applyNewLink(item, credentials, response.etag)
                },
                downloadJobExtraConfig = null,
            )
            downloadSystem.userManualResume(target.id)
            notify(
                target.id,
                Res.string.refresh_link_done_title.asStringSource(),
                Res.string.refresh_link_done_description.asStringSourceWithARgs(
                    Res.string.refresh_link_done_description_createArgs(name = target.name)
                ),
                NotificationType.Success,
            )
            true
        }
    }

    private fun notify(
        id: Long,
        title: ir.amirab.util.compose.StringSource,
        description: ir.amirab.util.compose.StringSource,
        type: NotificationType,
        kind: String = "state",
    ) {
        runCatching {
            notificationSender().sendNotification("refreshLink=$id:$kind", title, description, type)
        }
    }

    companion object {
        fun applyNewLink(item: IDownloadItem, credentials: HttpDownloadCredentials, newETag: String?) {
            if (item !is HttpDownloadItem) return
            item.link = credentials.link
            item.headers = credentials.headers
            credentials.downloadPage?.let { item.downloadPage = it }
            credentials.userAgent?.let { item.userAgent = it }
            // the size is the same (checked); a new server may name the same file with another ETag.
            // The user asked for this link, so take its ETag instead of failing with "file changed" (D-031).
            if (newETag != null) {
                item.serverETag = newETag
            }
        }

        /**
         * Same file name first; otherwise the only waiting item.
         */
        fun pickTarget(waiting: Collection<Waiting>, link: String, suggestedName: String?): Waiting? {
            if (waiting.isEmpty()) return null
            val names = listOfNotNull(suggestedName, fileNameOfLink(link))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            waiting.firstOrNull { w -> names.any { it.equals(w.name, ignoreCase = true) } }?.let { return it }
            return waiting.singleOrNull()
        }

        fun fileNameOfLink(link: String): String? {
            val path = link.substringBefore('#').substringBefore('?').substringAfterLast('/')
            if (path.isBlank()) return null
            return runCatching { URLDecoder.decode(path.replace("+", "%2B"), Charsets.UTF_8) }.getOrDefault(path)
        }
    }
}
