package com.abdownloadmanager.selfupdate

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class HttpStatusException(val code: Int) : IOException("The server answered with error $code") {
    val isTemporary get() = code >= 500 || code == 429 || code == 408
}

/**
 * Downloads a package into `<hash>.part` and renames it only after its size and SHA-256 match. The part file is named by
 * the hash of the package, so it is never continued with another version; a server that ignores Range starts it again.
 */
class PackageDownloader(
    private val folder: File,
    private val client: () -> OkHttpClient,
    private val retryDelays: List<Duration> = listOf(2.seconds, 5.seconds, 15.seconds, 30.seconds, 60.seconds),
) {
    fun finishedFile(item: UpdatePackage) = File(folder, item.name)
    private fun partFile(item: UpdatePackage) = File(folder, item.sha256.take(16) + ".part")
    fun downloadedSize(item: UpdatePackage) = partFile(item).length()

    suspend fun download(
        item: UpdatePackage,
        onProgress: (done: Long, bytesPerSecond: Long) -> Unit,
        onVerify: () -> Unit,
    ): File = withContext(Dispatchers.IO) {
        folder.mkdirs()
        val part = partFile(item)
        finishedFile(item).let { if (matches(it, item)) return@withContext it }
        // files of other versions
        folder.listFiles { f -> (f.extension == "part" || f.extension == "exe") && f != part }?.forEach { it.delete() }
        if (part.length() > item.size) part.delete()
        if (folder.usableSpace < item.size - part.length() + SPARE_SPACE) {
            throw UpdateException("There is not enough free disk space to download the update.")
        }
        var failures = 0
        while (part.length() < item.size) {
            val before = part.length()
            try {
                transfer(item, part, onProgress)
                if (part.length() < item.size) throw IOException("The connection was closed too early")
            } catch (e: IOException) {
                ensureActive()
                if (e is HttpStatusException && !e.isTemporary) throw e
                if (part.length() > before) failures = 0 // it moves on, keep trying
                val wait = retryDelays.getOrNull(failures++) ?: throw e
                onProgress(part.length(), 0)
                delay(wait)
            }
        }
        onVerify()
        if (!matches(part, item)) {
            part.delete()
            throw UpdateException("The downloaded update is damaged or was changed. It was deleted.")
        }
        val target = finishedFile(item)
        target.delete()
        if (!part.renameTo(target)) throw UpdateException("The downloaded update could not be saved.")
        target
    }

    private suspend fun transfer(item: UpdatePackage, part: File, onProgress: (Long, Long) -> Unit) = coroutineScope {
        val offset = part.length()
        val call = client().newCall(
            Request.Builder().url(item.url).apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
        )
        // a blocked read does not notice the cancellation by itself
        val canceller = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { response ->
                val start = startOf(response, offset, part)
                RandomAccessFile(part, "rw").use { output ->
                    output.setLength(start)
                    output.seek(start)
                    copy(response, output, start, item.size, onProgress)
                }
            }
        } finally {
            canceller.cancel()
        }
    }

    private fun startOf(response: Response, offset: Long, part: File): Long = when {
        response.code == 206 && response.header("Content-Range")?.startsWith("bytes $offset-") == true -> offset
        response.code == 200 -> 0
        response.code == 206 || response.code == 416 -> {
            part.delete()
            throw IOException("The server can't continue the download")
        }

        else -> throw HttpStatusException(response.code)
    }

    private fun CoroutineScope.copy(
        response: Response, output: RandomAccessFile, start: Long, size: Long, onProgress: (Long, Long) -> Unit,
    ) {
        val input = response.body!!.byteStream()
        val buffer = ByteArray(64 * 1024)
        var done = start
        var reportedAt = System.nanoTime()
        var reportedBytes = done
        var speed = 0.0
        onProgress(done, 0)
        while (true) {
            ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (done + count > size) throw UpdateException("The downloaded update is larger than expected.")
            output.write(buffer, 0, count)
            done += count
            val now = System.nanoTime()
            if (now - reportedAt > 250_000_000) {
                val current = (done - reportedBytes) * 1e9 / (now - reportedAt)
                speed = if (speed == 0.0) current else speed * 0.8 + current * 0.2
                reportedAt = now
                reportedBytes = done
                onProgress(done, speed.toLong())
            }
        }
        onProgress(done, speed.toLong())
    }

    companion object {
        private const val SPARE_SPACE = 50L * 1024 * 1024

        fun matches(file: File, item: UpdatePackage): Boolean {
            if (!file.isFile || file.length() != item.size) return false
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) } == item.sha256
        }
    }
}
