package ir.amirab.downloader.downloaditem.ytdlp

import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.destination.DownloadDestination
import ir.amirab.downloader.part.DownloadPart
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** yt-dlp writes into [tempDirectory] by itself, only the finished file is moved to its place */
class YtDlpDownloadDestination(
    val tempDirectory: File,
    outputFile: File,
) : DownloadDestination(outputFile) {
    @Volatile
    var finishedFile: File? = null

    override fun onAllPartsCompleted(onProgressUpdate: (Int?) -> Unit) {
        onProgressUpdate(null)
        val source = requireNotNull(finishedFile) { "there is no finished file" }
        prepareDestinationFolder(outputFile)
        try {
            Files.move(
                source.toPath(), outputFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            // another drive: a half copied file never has the final name
            val partial = File(outputFile.parentFile, "${outputFile.name}.moving")
            try {
                Files.copy(source.toPath(), partial.toPath(), StandardCopyOption.REPLACE_EXISTING)
                Files.move(partial.toPath(), outputFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                partial.delete()
            }
        }
        super.onAllPartsCompleted(onProgressUpdate)
    }

    override fun cleanUpJunkFiles() {
        tempDirectory.deleteRecursively()
    }

    override fun getWriterFor(part: DownloadPart): DestWriter = error("yt-dlp writes its files itself")
    override fun canGetFileWriter() = false
    override suspend fun prepareFile(onProgressUpdate: (Int?) -> Unit) {}
    override suspend fun isDownloadedPartsIsValid() = true
    override fun flush() {}
}
