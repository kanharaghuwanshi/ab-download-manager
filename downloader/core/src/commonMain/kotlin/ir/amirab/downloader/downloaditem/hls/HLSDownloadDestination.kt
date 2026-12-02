package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.destination.DownloadDestination
import ir.amirab.downloader.destination.SegmentedDownloadDestination
import ir.amirab.downloader.media.MediaContainer
import ir.amirab.downloader.media.MediaMuxer
import ir.amirab.downloader.media.MediaTrack
import ir.amirab.downloader.media.MuxerNotAvailableException
import ir.amirab.downloader.part.DownloadPart
import ir.amirab.downloader.part.MediaSegment
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * MyIDM: joins the segments of every track and, when needed, puts the tracks into one file with [muxer]:
 * always for separate audio, and for a single track when the file name asks for another container.
 */
class HLSDownloadDestination(
    tempDirectory: File,
    private val getParts: () -> List<MediaSegment>,
    private val muxer: MediaMuxer?,
    outputFile: File,
) : SegmentedDownloadDestination(
    tempDirectory = tempDirectory,
    getFileName = { part: DownloadPart -> part.getID().toString() },
    getAllParts = getParts,
    appendMode = false,
    outputFile = outputFile,
) {
    fun isEncryptedMp4(part: MediaSegment): Boolean = runCatching {
        MediaContainer.isEncryptedMp4(tempDirectory.resolve(part.getID().toString()))
    }.getOrDefault(false)

    override fun assembleOutput(onProgressUpdate: (Int?) -> Unit) {
        val tracks = getParts().sortedBy { it.getID() }.groupBy { it.track }.toSortedMap().values
            .map { parts -> parts.map { tempDirectory.resolve(it.getID().toString()) } }
        val timeOffsets = getParts().filter { StreamTrack.isFirstPart(it) }.associate { it.track to (it.timeOffset ?: 0.0) }
        if (tracks.size == 1 && !needsRemux(tracks.single().first())) {
            assemble(tracks.single(), outputFile, onProgressUpdate)
            return
        }
        val muxer = muxer?.takeIf { it.isAvailable() }
        if (muxer == null) {
            if (tracks.size > 1) throw MuxerNotAvailableException()
            // plays anyway, players look at the content and not at the extension
            assemble(tracks.single(), outputFile, onProgressUpdate)
            return
        }
        DownloadDestination.prepareDestinationFolder(outputFile)
        val joined = tracks.mapIndexed { index, files ->
            val file = tempDirectory.resolve("track-$index").also { assemble(files, it, onProgressUpdate) }
            MediaTrack(file, timeOffsets[index] ?: 0.0)
        }
        onProgressUpdate(null)
        // written under another name, so a half written file never has the final name
        val partial = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.muxing.${outputFile.extension}")
        try {
            muxer.mux(joined, partial)
            Files.move(partial.toPath(), outputFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
            joined.forEach { it.file.delete() }
        }
    }

    private fun needsRemux(firstFile: File): Boolean {
        val actual = runCatching { MediaContainer.detect(firstFile) }.getOrNull() ?: return false
        return when (outputFile.extension.lowercase()) {
            "ts" -> actual != MediaContainer.MpegTs
            // fragmented MP4 is a valid .mp4, but many players can't seek in it
            "mp4", "m4v", "mov", "m4a", "mkv" -> true
            else -> false
        }
    }
}
