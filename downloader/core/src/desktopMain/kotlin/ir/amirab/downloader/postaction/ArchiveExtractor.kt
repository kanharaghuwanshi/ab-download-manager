package ir.amirab.downloader.postaction

import ir.amirab.downloader.ytdlp.ToolFinder
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.name
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** MyIDM: what [ArchiveExtractor.inspect] found out about a file name */
sealed interface ArchiveInfo {
    /** [baseName]: the name without the archive extension(s), e.g. `movie` for `movie.part1.rar` */
    data class Archive(val baseName: String, val multiVolume: Boolean) : ArchiveInfo

    /** a later volume (`.part2.rar`, `.r00`, `.7z.002`): the first volume is extracted, not this one */
    data object LaterVolume : ArchiveInfo
    data object NotAnArchive : ArchiveInfo
}

class ExtractException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { NoTool, NeedsPassword, Unsafe, Failed }
}

class ExtractResult(val output: File, val fileCount: Int, val tool: String)

/**
 * MyIDM: extracts an archive after a download (D-035) with an external tool:
 * 7-Zip when it is installed (or in the tools folder), else Windows' own `tar.exe` (bsdtar/libarchive: zip, 7z, rar, tar.*).
 *
 * Nothing is written outside the download folder: the archive is listed first (entries with `..` or an absolute path stop
 * it), extracted into a new hidden folder, checked again (no links, every file inside) and only then moved to its place.
 * A single top folder or file in the archive is moved up instead of being wrapped in another folder.
 */
class ArchiveExtractor(
    private val toolsFolder: () -> File?,
    private val timeout: Duration = 2.hours,
) {
    private sealed class Tool(val file: File) {
        class SevenZip(file: File) : Tool(file)
        class BsdTar(file: File) : Tool(file)
    }

    private fun sevenZip(): File? {
        ToolFinder.find(toolsFolder(), "7z")?.let { return it }
        if (!ToolProcess.isWindows) return ToolFinder.onPath("7zz")
        return listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramW6432"), System.getenv("ProgramFiles(x86)"))
            .map { File(it, "7-Zip\\7z.exe") }
            .firstOrNull { it.isAbsolute && it.isFile }
    }

    private fun bsdTar(): File? {
        if (ToolProcess.isWindows) {
            // the one of Windows, not a tar.exe that is somewhere on the PATH (that may be GNU tar, which can't read zip/rar)
            val root = System.getenv("SystemRoot") ?: return null
            return File(root, "System32\\tar.exe").takeIf { it.isAbsolute && it.isFile }
        }
        return ToolFinder.onPath("bsdtar")
    }

    fun toolName(): String? = sevenZip()?.let { "7-Zip" } ?: bsdTar()?.let { "tar" }

    suspend fun extract(archive: File, deleteArchive: Boolean): ExtractResult {
        val info = inspect(archive.name)
        require(info is ArchiveInfo.Archive) { "${archive.name} is not the first part of an archive" }
        val needs7zip = info.multiVolume || hasOldStyleVolumes(archive)
        val tool = sevenZip()?.let { Tool.SevenZip(it) }
            ?: if (needs7zip) throw ExtractException(ExtractException.Reason.NoTool, "archives in several parts need 7-Zip")
            else bsdTar()?.let { Tool.BsdTar(it) }
                ?: throw ExtractException(ExtractException.Reason.NoTool, "no tool to extract archives (install 7-Zip)")
        val folder = archive.absoluteFile.parentFile
        checkEntries(tool, archive)

        val work = File(folder, ".${info.baseName}.abdm-extract")
        work.deleteRecursively()
        if (!work.mkdirs()) throw ExtractException(ExtractException.Reason.Failed, "can't create a folder in $folder")
        try {
            val result = ToolProcess.run(extractCommand(tool, archive, work), folder, timeout)
            if (!result.isSuccess) throw failure(result)
            val count = checkExtracted(work.toPath())
            val output = moveIntoPlace(work, folder, info.baseName)
            if (deleteArchive) volumesOf(archive).forEach { it.delete() }
            return ExtractResult(output, count, if (tool is Tool.SevenZip) "7-Zip" else "tar")
        } finally {
            work.deleteRecursively()
        }
    }

    private fun extractCommand(tool: Tool, archive: File, into: File) = when (tool) {
        // a made up password: an archive without one ignores it, one with a password fails at once instead of asking
        is Tool.SevenZip -> listOf(tool.file.path, "x", "-y", "-bd", "-p$NO_PASSWORD", "-o${into.path}", "--", archive.path)
        is Tool.BsdTar -> listOf(tool.file.path, "-x", "-f", archive.path, "-C", into.path)
    }

    private suspend fun checkEntries(tool: Tool, archive: File) {
        val command = when (tool) {
            is Tool.SevenZip -> listOf(tool.file.path, "l", "-slt", "-ba", "-sccUTF-8", "-p$NO_PASSWORD", "--", archive.path)
            is Tool.BsdTar -> listOf(tool.file.path, "-t", "-f", archive.path)
        }
        val result = ToolProcess.run(command, archive.absoluteFile.parentFile, timeout)
        if (!result.isSuccess) throw failure(result)
        val names = when (tool) {
            is Tool.SevenZip -> result.output.lines().filter { it.startsWith("Path = ") }.map { it.removePrefix("Path = ") }
            is Tool.BsdTar -> result.output.lines().filter { it.isNotBlank() }
        }
        names.firstOrNull { !isSafeEntry(it) }?.let {
            throw ExtractException(ExtractException.Reason.Unsafe, "the archive wants to write outside its folder ($it)")
        }
    }

    private fun failure(result: ToolResult): ExtractException {
        val text = result.output.lowercase()
        return if ("password" in text || "passphrase" in text || "encrypt" in text) {
            ExtractException(ExtractException.Reason.NeedsPassword, "the archive has a password (not supported yet)")
        } else {
            ExtractException(ExtractException.Reason.Failed, "extracting failed (exit code ${result.exitCode}): ${result.tail(3)}")
        }
    }

    /** no links (they could point anywhere) and nothing outside [root]; returns the number of files */
    private fun checkExtracted(root: Path): Int {
        val realRoot = root.toRealPath()
        var files = 0
        Files.walk(root).use { paths ->
            for (path in paths) {
                val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (attributes.isSymbolicLink || attributes.isOther) {
                    throw ExtractException(ExtractException.Reason.Unsafe, "the archive contains a link (${path.name})")
                }
                if (!path.toRealPath(LinkOption.NOFOLLOW_LINKS).startsWith(realRoot)) {
                    throw ExtractException(ExtractException.Reason.Unsafe, "a file is outside the folder (${path.name})")
                }
                if (attributes.isRegularFile) files++
            }
        }
        return files
    }

    private fun moveIntoPlace(work: File, folder: File, baseName: String): File {
        val top = work.listFiles().orEmpty()
        if (top.isEmpty()) throw ExtractException(ExtractException.Reason.Failed, "the archive is empty")
        return if (top.size == 1) {
            val single = top.single()
            val target = uniqueFile(folder, single.name, keepExtension = !single.isDirectory)
            Files.move(single.toPath(), target.toPath())
            target
        } else {
            val target = uniqueFile(folder, baseName, keepExtension = false)
            Files.move(work.toPath(), target.toPath())
            target
        }
    }

    companion object {
        private const val NO_PASSWORD = "abdm-no-password"
        private val PART_RAR = Regex("""(?i)^(.+)\.part(\d+)\.rar$""")
        private val SPLIT = Regex("""(?i)^(.+)\.(7z|zip|rar)\.(\d{3})$""")
        private val OLD_VOLUME = Regex("""(?i)^.+\.(r\d\d|z\d\d)$""")
        private val EXTENSIONS = listOf(
            ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst",
            ".tgz", ".tbz2", ".tbz", ".txz", ".tzst",
            ".zip", ".7z", ".rar", ".tar",
        )

        fun inspect(fileName: String): ArchiveInfo {
            PART_RAR.matchEntire(fileName)?.let { match ->
                val number = match.groupValues[2].toIntOrNull() ?: return ArchiveInfo.NotAnArchive
                return if (number == 1) ArchiveInfo.Archive(match.groupValues[1], multiVolume = true) else ArchiveInfo.LaterVolume
            }
            SPLIT.matchEntire(fileName)?.let { match ->
                return if (match.groupValues[3].toInt() == 1) {
                    ArchiveInfo.Archive(match.groupValues[1], multiVolume = true)
                } else ArchiveInfo.LaterVolume
            }
            if (OLD_VOLUME.matches(fileName)) return ArchiveInfo.LaterVolume
            val extension = EXTENSIONS.firstOrNull { fileName.endsWith(it, ignoreCase = true) }
                ?: return ArchiveInfo.NotAnArchive
            val base = fileName.dropLast(extension.length)
            if (base.isBlank()) return ArchiveInfo.NotAnArchive
            return ArchiveInfo.Archive(base, multiVolume = false)
        }

        /** relative, without `..`, without a drive or a leading slash */
        fun isSafeEntry(name: String): Boolean {
            if (name.isEmpty()) return true
            if (name.any { it.code < 32 }) return false
            if (name.startsWith("/") || name.startsWith("\\")) return false
            if (name.length >= 2 && name[1] == ':') return false
            return name.split('/', '\\').none { it == ".." }
        }

        /** `x.rar` with `x.r00`, or `x.zip` with `x.z01`: old style volumes */
        private fun hasOldStyleVolumes(archive: File): Boolean {
            val stem = archive.name.substringBeforeLast('.')
            val letter = archive.extension.lowercase().firstOrNull() ?: return false
            if (letter != 'r' && letter != 'z') return false
            return archive.absoluteFile.parentFile.listFiles().orEmpty().any {
                it.name.startsWith("$stem.", ignoreCase = true) && OLD_VOLUME.matches(it.name) &&
                        it.extension.lowercase().first() == letter
            }
        }

        /** the archive and its other volumes, for "delete after extracting" */
        internal fun volumesOf(archive: File): List<File> {
            val folder = archive.absoluteFile.parentFile
            val siblings = folder.listFiles().orEmpty().toList()
            PART_RAR.matchEntire(archive.name)?.let { match ->
                val base = match.groupValues[1]
                return siblings.filter { sibling ->
                    PART_RAR.matchEntire(sibling.name)?.groupValues?.get(1).equals(base, ignoreCase = true)
                }
            }
            SPLIT.matchEntire(archive.name)?.let { match ->
                val base = "${match.groupValues[1]}.${match.groupValues[2]}"
                return siblings.filter { sibling ->
                    SPLIT.matchEntire(sibling.name)?.let { "${it.groupValues[1]}.${it.groupValues[2]}" }
                        .equals(base, ignoreCase = true)
                }
            }
            val stem = archive.name.substringBeforeLast('.')
            val letter = archive.extension.lowercase().firstOrNull()
            val old = if (letter == 'r' || letter == 'z') siblings.filter {
                it.name.startsWith("$stem.", ignoreCase = true) && OLD_VOLUME.matches(it.name) &&
                        it.extension.lowercase().first() == letter
            } else emptyList()
            return listOf(archive) + old
        }

        /** `name`, `name (2)`, `name (3)`… with the extension kept for files */
        fun uniqueFile(folder: File, name: String, keepExtension: Boolean = true): File {
            var candidate = File(folder, name)
            if (!candidate.exists()) return candidate
            val dot = name.lastIndexOf('.').takeIf { it > 0 && keepExtension }
            val stem = dot?.let { name.substring(0, it) } ?: name
            val extension = dot?.let { name.substring(it) } ?: ""
            var n = 2
            while (candidate.exists()) {
                candidate = File(folder, "$stem ($n)$extension")
                n++
            }
            return candidate
        }
    }
}
