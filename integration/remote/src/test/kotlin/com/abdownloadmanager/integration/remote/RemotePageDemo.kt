package com.abdownloadmanager.integration.remote

import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/**
 * Opt-in: serves the phone page with fake downloads on http://127.0.0.1:15153/#t=demo-token-for-the-ui-check-0000 for
 * ABDM_REMOTE_DEMO_SECONDS seconds, to look at the page in a browser without the app. The buttons change the fake state.
 */
class RemotePageDemo {
    @Test
    fun servePage() {
        val seconds = System.getenv("ABDM_REMOTE_DEMO_SECONDS")?.toLongOrNull() ?: return
        val handler = object : RemoteHandler {
            val downloads = mutableListOf(
                download(1, "debian-13.8.0-amd64-netinst.iso", RemoteDownloadStatus.Downloading, 790626304, 412000000, 3_400_000),
                download(2, "Big Buck Bunny 1080p (a very long name to see how it is cut on a phone).mp4", RemoteDownloadStatus.Paused, 276134947, 98000000, 0),
                download(3, "magnet torrent", RemoteDownloadStatus.Downloading, -1, 5_000_000, 120_000),
                download(4, "server-gone.zip", RemoteDownloadStatus.Error, 52428800, 1000000, 0),
                download(5, "later.7z", RemoteDownloadStatus.Added, 10485760, 0, 0),
                download(6, "mini.iso", RemoteDownloadStatus.Completed, 67108864, 67108864, 0),
            )
            var queueActive = false
            var limit = RemoteSpeedLimit(RemoteSpeedLimitMode.Off, 262144)
            fun download(id: Long, name: String, status: String, size: Long, done: Long, speed: Long) = RemoteDownload(
                id = id, name = name, status = status, size = size, downloaded = done,
                percent = if (size > 0) (done * 100 / size).toInt() else null, speed = speed,
                remainingSeconds = if (speed > 0 && size > 0) (size - done) / speed else null,
                canPause = status == RemoteDownloadStatus.Downloading,
                canResume = status in setOf(RemoteDownloadStatus.Paused, RemoteDownloadStatus.Error, RemoteDownloadStatus.Added),
                dateAdded = id, completeTime = if (status == RemoteDownloadStatus.Completed) id else -1,
            )

            fun setStatus(id: Long, status: String): Boolean {
                val i = downloads.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return false
                val d = downloads[i]
                downloads[i] = download(d.id, d.name, status, d.size, d.downloaded,
                    if (status == RemoteDownloadStatus.Downloading) 1_000_000 else 0)
                return true
            }

            override fun state() = RemoteState(
                downloads = downloads.toList(),
                queues = listOf(RemoteQueue(0, "Main", queueActive, 2), RemoteQueue(1, "Night", false, 0)),
                speedLimit = limit,
                totalSpeed = downloads.sumOf { it.speed },
            )

            override suspend fun add(request: RemoteAddRequest): RemoteAddResult {
                val links = request.links.split(Regex("""\s+""")).filter { it.startsWith("http") || it.startsWith("magnet:") }
                links.forEach { link ->
                    downloads += download(downloads.size + 1L, link.substringAfterLast('/'),
                        if (request.start) RemoteDownloadStatus.Downloading else RemoteDownloadStatus.Added, -1, 0, 0)
                }
                return RemoteAddResult(added = links.size, ignored = 0)
            }

            override suspend fun pause(id: Long) = setStatus(id, RemoteDownloadStatus.Paused)
            override suspend fun resume(id: Long) = setStatus(id, RemoteDownloadStatus.Downloading)
            override suspend fun startQueue(id: Long) = (id == 0L).also { if (it) queueActive = true }
            override suspend fun stopQueue(id: Long) = (id == 0L).also { if (it) queueActive = false }
            override suspend fun stopAll() {
                queueActive = false
                downloads.filter { it.canPause }.forEach { setStatus(it.id, RemoteDownloadStatus.Paused) }
            }

            override fun setSpeedLimit(limit: RemoteSpeedLimit) {
                this.limit = limit
            }
        }
        val server = RemoteServer(handler)
        runBlocking {
            server.apply(RemoteServerSettings(port = 15153, token = "demo-token-for-the-ui-check-0000", host = "127.0.0.1"))
            println("demo: ${server.status.value}")
            Thread.sleep(seconds * 1000)
            server.apply(null)
        }
    }
}
