package ir.amirab.downloader.ytdlp

import ir.amirab.downloader.utils.throwIfCancelled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * MyIDM: keeps yt-dlp in the app's tools folder. The file comes from the official GitHub release and is used only when
 * its SHA-256 is the one in the release's checksum file.
 */
class YtDlpInstaller(
    private val toolsFolder: File,
    private val client: () -> OkHttpClient,
    private val scope: CoroutineScope,
    private val releaseBase: String = "https://github.com/yt-dlp/yt-dlp/releases",
    private val updateInterval: Duration = 7.days,
) {
    private val lock = Mutex()
    private val target = File(toolsFolder, ToolFinder.executableName("yt-dlp"))

    // last modified = when we last looked for an update, also when there was nothing new
    private val checkedFile = File(toolsFolder, "yt-dlp.checked")

    /** null when it can't be installed and there is no other copy */
    suspend fun findOrInstall(): Pair<File?, Throwable?> {
        ToolFinder.inFolder(toolsFolder, "yt-dlp")?.let {
            updateInBackground()
            return it to null
        }
        // a copy that the user has installed may be old, sites change often: prefer our own
        val failure = runCatching { lock.withLock { if (!target.isFile) install() } }.throwIfCancelled().exceptionOrNull()
        return (ToolFinder.find(toolsFolder, "yt-dlp")) to failure
    }

    private fun updateInBackground() {
        // a file the user has put here by hand has no check file; it gets updates like ours
        val age = System.currentTimeMillis() - checkedFile.lastModified()
        if (age < updateInterval.inWholeMilliseconds || lock.isLocked) return
        scope.launch(Dispatchers.IO) {
            try {
                lock.withLock { install() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // the old one keeps working (offline, or in use by a running download); tried again with the next start
                println("yt-dlp was not updated: ${e.message}")
            }
        }
    }

    private suspend fun install() = runInterruptible(Dispatchers.IO) {
        toolsFolder.mkdirs()
        val asset = if (target.name.endsWith(".exe")) "yt-dlp.exe" else "yt-dlp"
        // one release for both files, "latest" could change in between
        val tag = latestTag()
        val expected = text("$releaseBase/download/$tag/SHA2-256SUMS").lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size == 2 && it[1].removePrefix("*") == asset }
            ?.first()?.lowercase()
            ?.takeIf { Regex("[0-9a-f]{64}").matches(it) }
            ?: throw IOException("no checksum for $asset in release $tag")
        if (!target.isFile || sha256(target) != expected) {
            val partial = File(toolsFolder, "${target.name}.download")
            try {
                download("$releaseBase/download/$tag/$asset", partial)
                if (sha256(partial) != expected) throw IOException("the checksum of the downloaded yt-dlp is wrong")
                partial.setExecutable(true)
                // fails while the old one is running (Windows), then it is tried again later
                Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                partial.delete()
            }
        }
        checkedFile.writeText(tag)
        checkedFile.setLastModified(System.currentTimeMillis())
        Unit
    }

    private fun latestTag(): String {
        val noRedirects = client().newBuilder().followRedirects(false).build()
        noRedirects.newCall(Request.Builder().url("$releaseBase/latest").build()).execute().use { response ->
            val tag = response.header("Location")?.substringAfter("/tag/", "")?.trim('/')
            return tag?.takeIf { Regex("[0-9][0-9.]{7,20}").matches(it) }
                ?: throw IOException("the latest release was not found (HTTP ${response.code})")
        }
    }

    private fun text(url: String): String = client().newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code} for $url")
        it.body.string()
    }

    private fun download(url: String, file: File) = client().newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code} for $url")
        it.body.byteStream().use { input -> file.outputStream().use { output -> input.copyTo(output) } }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
