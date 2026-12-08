package ir.amirab.downloader.torrent

import ir.amirab.downloader.utils.throwIfCancelled
import ir.amirab.downloader.ytdlp.ToolFinder
import kotlinx.coroutines.Dispatchers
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
import java.util.zip.ZipInputStream

/**
 * MyIDM: puts aria2c into the app's tools folder. aria2 has had no release since 1.37.0 (2023) and publishes no checksums,
 * so the archive and its SHA-256 are fixed here (D-034). A copy on the PATH or put into the folder by hand is used as it is.
 */
class Aria2Installer(
    private val toolsFolder: File,
    private val client: () -> OkHttpClient,
) {
    private val lock = Mutex()

    /** null when it can't be installed and there is no other copy */
    suspend fun findOrInstall(): Pair<File?, Throwable?> {
        ToolFinder.find(toolsFolder, TOOL)?.let { return it to null }
        if (!isWindows) return null to IOException("install aria2c with the package manager of the system")
        val failure = runCatching {
            lock.withLock { if (ToolFinder.inFolder(toolsFolder, TOOL) == null) install() }
        }.throwIfCancelled().exceptionOrNull()
        return ToolFinder.find(toolsFolder, TOOL) to failure
    }

    private suspend fun install() = runInterruptible(Dispatchers.IO) {
        toolsFolder.mkdirs()
        val archive = File(toolsFolder, "aria2.zip.download")
        val partial = File(toolsFolder, "aria2c.exe.download")
        try {
            client().newCall(Request.Builder().url(ARCHIVE_URL).build()).execute().use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code} for $ARCHIVE_URL")
                it.body.byteStream().use { input -> archive.outputStream().use { output -> input.copyTo(output) } }
            }
            if (sha256(archive) != ARCHIVE_SHA256) throw IOException("the checksum of the downloaded aria2 is wrong")
            ZipInputStream(archive.inputStream()).use { zip ->
                var found = false
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.substringAfterLast('/') == "aria2c.exe") {
                        partial.outputStream().use { zip.copyTo(it) }
                        found = true
                        break
                    }
                }
                if (!found) throw IOException("aria2c.exe is not in the archive")
            }
            Files.move(partial.toPath(), File(toolsFolder, "aria2c.exe").toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            archive.delete()
            partial.delete()
        }
        Unit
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

    private companion object {
        const val TOOL = "aria2c"
        val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", true)
        const val ARCHIVE_URL =
            "https://github.com/aria2/aria2/releases/download/release-1.37.0/aria2-1.37.0-win-64bit-build1.zip"

        // checked on 2026-12-09 against the Scoop manifest of aria2 1.37.0-1
        const val ARCHIVE_SHA256 = "67d015301eef0b612191212d564c5bb0a14b5b9c4796b76454276a4d28d9b288"
    }
}
