package ir.amirab.downloader

import ir.amirab.downloader.postaction.ArchiveExtractor
import ir.amirab.downloader.postaction.ArchiveInfo
import ir.amirab.downloader.postaction.CommandException
import ir.amirab.downloader.postaction.CommandTemplate
import ir.amirab.downloader.postaction.ConvertPreset
import ir.amirab.downloader.postaction.ExtractException
import ir.amirab.downloader.postaction.MediaConverter
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** MyIDM Phase 9: the tools behind the post-download actions (extract, convert, command) */
class PostActionToolsTest {
    private val dir = Files.createTempDirectory("abdm-postaction").toFile()
    private val isWindows = System.getProperty("os.name").startsWith("Windows", true)

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun aFileNameStaysOneArgument() {
        val template = CommandTemplate.parse("""  "C:\Program Files\Tool\tool.exe" --in {file} "{folder}\out dir"  -n={name} """)
        val file = File(dir, "my file & more.zip")
        val args = template.expand(CommandTemplate.values(file))
        assertEquals(
            listOf("C:\\Program Files\\Tool\\tool.exe", "--in", file.absolutePath, "${dir.absolutePath}\\out dir", "-n=my file & more.zip"),
            args,
        )
        // a value that looks like a placeholder is not filled in again
        val tricky = File(dir, "{file}.txt")
        assertEquals("-n={file}.txt", CommandTemplate.parse("tool -n={name}").expand(CommandTemplate.values(tricky))[1])
    }

    @Test
    fun unusableCommandsAreRefused() {
        assertFailsWith<CommandException> { CommandTemplate.parse("   ") }
        assertFailsWith<CommandException> { CommandTemplate.parse("{file} --x") }
        assertFailsWith<CommandException> { CommandTemplate.parse("tool \"unclosed") }
        // cmd.exe would read "&" in the name as a second command
        assertFailsWith<CommandException> {
            CommandTemplate.parse("C:\\scripts\\after.bat {file}").expand(CommandTemplate.values(File(dir, "a & calc.exe")))
        }
        CommandTemplate.parse("C:\\scripts\\after.bat {file}").expand(CommandTemplate.values(File(dir, "plain name.zip")))
    }

    @Test
    fun archiveNamesAndVolumes() {
        assertEquals(ArchiveInfo.Archive("movie", false), ArchiveExtractor.inspect("movie.zip"))
        assertEquals(ArchiveInfo.Archive("data.v2", false), ArchiveExtractor.inspect("data.v2.tar.gz"))
        assertEquals(ArchiveInfo.Archive("movie", true), ArchiveExtractor.inspect("movie.part01.rar"))
        assertEquals(ArchiveInfo.LaterVolume, ArchiveExtractor.inspect("movie.part02.rar"))
        assertEquals(ArchiveInfo.Archive("big", true), ArchiveExtractor.inspect("big.7z.001"))
        assertEquals(ArchiveInfo.LaterVolume, ArchiveExtractor.inspect("big.7z.002"))
        assertEquals(ArchiveInfo.LaterVolume, ArchiveExtractor.inspect("old.r00"))
        assertEquals(ArchiveInfo.NotAnArchive, ArchiveExtractor.inspect("video.mp4"))
        assertEquals(ArchiveInfo.NotAnArchive, ArchiveExtractor.inspect(".zip"))
        assertTrue(ArchiveExtractor.isSafeEntry("folder/sub/file.txt"))
        assertFalse(ArchiveExtractor.isSafeEntry("../evil.txt"))
        assertFalse(ArchiveExtractor.isSafeEntry("a\\..\\..\\evil.txt"))
        assertFalse(ArchiveExtractor.isSafeEntry("/etc/passwd"))
        assertFalse(ArchiveExtractor.isSafeEntry("C:\\Windows\\evil.dll"))
    }

    private fun zip(name: String, vararg entries: Pair<String, String>): File {
        val file = File(dir, name)
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (path, text) ->
                out.putNextEntry(ZipEntry(path))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    private fun extractor() = ArchiveExtractor({ null })

    @Test
    fun zipIsExtractedIntoAFolderAndTheArchiveDeleted() = runBlocking {
        if (extractor().toolName() == null) return@runBlocking println("SKIPPED: no 7-Zip / tar")
        val archive = zip("photos.zip", "a.txt" to "one", "sub/b.txt" to "two")
        val result = extractor().extract(archive, deleteArchive = true)
        assertEquals(File(dir, "photos").canonicalFile, result.output.canonicalFile)
        assertEquals(2, result.fileCount)
        assertEquals("two", File(dir, "photos/sub/b.txt").readText())
        assertFalse(archive.exists())
        // the same archive again: a second folder, the first one untouched
        val again = extractor().extract(zip("photos.zip", "a.txt" to "new", "c.txt" to "three"), deleteArchive = false)
        assertEquals("photos (2)", again.output.name)
        assertEquals("one", File(dir, "photos/a.txt").readText())
        assertTrue(File(dir, "photos.zip").exists())
        assertTrue(dir.listFiles()!!.none { it.name.contains("abdm-extract") })
    }

    @Test
    fun aSingleTopFolderIsNotWrappedAgain() = runBlocking {
        if (extractor().toolName() == null) return@runBlocking println("SKIPPED: no 7-Zip / tar")
        val result = extractor().extract(zip("tool-1.2.zip", "tool-1.2/bin/run.txt" to "x", "tool-1.2/readme.txt" to "y"), false)
        assertEquals("tool-1.2", result.output.name)
        assertTrue(File(dir, "tool-1.2/bin/run.txt").isFile)
    }

    @Test
    fun anArchiveThatWritesOutsideIsRefused() = runBlocking {
        if (extractor().toolName() == null) return@runBlocking println("SKIPPED: no 7-Zip / tar")
        val inner = File(dir, "inner").apply { mkdirs() }
        val archive = zip("inner/evil.zip", "ok.txt" to "ok", "../escaped.txt" to "bad")
        val e = assertFailsWith<ExtractException> { extractor().extract(archive, deleteArchive = true) }
        assertEquals(ExtractException.Reason.Unsafe, e.reason)
        assertFalse(File(dir, "escaped.txt").exists())
        assertTrue(archive.exists(), "the archive is kept when extracting fails")
        assertTrue(inner.listFiles()!!.all { it.name == "evil.zip" })
    }

    @Test
    fun tarGzWithWindowsTar() = runBlocking {
        val tar = System.getenv("SystemRoot")?.let { File(it, "System32\\tar.exe") }?.takeIf { it.isFile }
            ?: return@runBlocking println("SKIPPED: no Windows tar.exe")
        val source = File(dir, "src/notes").apply { mkdirs() }
        File(source, "n1.txt").writeText("hello")
        File(source, "n2.txt").writeText("world")
        val archive = File(dir, "notes.tar.gz")
        val made = ProcessBuilder(tar.path, "-czf", archive.path, "-C", File(dir, "src").path, "notes").inheritIO().start().waitFor()
        assertEquals(0, made)
        File(dir, "src").deleteRecursively()
        val result = extractor().extract(archive, deleteArchive = false)
        assertEquals("notes", result.output.name)
        assertEquals("world", File(dir, "notes/n2.txt").readText())
    }

    @Test
    fun ffmpegMakesAnMp3() = runBlocking {
        val converter = MediaConverter({ null })
        val ffmpeg = converter.ffmpeg() ?: return@runBlocking println("SKIPPED: no ffmpeg")
        val video = File(dir, "clip & test.mp4")
        val made = ProcessBuilder(
            ffmpeg.path, "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=duration=2:size=160x120:rate=10",
            "-f", "lavfi", "-i", "sine=frequency=440:duration=2", "-shortest", "-c:v", "libx264", "-c:a", "aac", video.path,
        ).inheritIO().start().waitFor()
        assertEquals(0, made)
        val mp3 = converter.convert(video, ConvertPreset.Mp3)
        assertEquals("clip & test.mp3", mp3.name)
        assertTrue(mp3.length() > 1000)
        assertEquals("ID3", mp3.readBytes().copyOf(3).decodeToString(), "an mp3 written by ffmpeg starts with an ID3 tag")
        // mp4 -> mp4 gets its own name, the original stays
        val mp4 = converter.convert(video, ConvertPreset.Mp4)
        assertEquals("clip & test (converted).mp4", mp4.name)
        assertTrue(video.isFile)
        // a video without sound can't become an mp3: a clear message, no file left behind
        val silent = File(dir, "silent.mp4")
        ProcessBuilder(
            ffmpeg.path, "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=duration=1:size=160x120:rate=10",
            "-c:v", "libx264", silent.path,
        ).inheritIO().start().waitFor()
        val e = assertFailsWith<ir.amirab.downloader.postaction.ConvertException> { converter.convert(silent, ConvertPreset.Mp3) }
        assertEquals("the file has no audio track", e.message)
        assertTrue(dir.listFiles()!!.none { it.name.startsWith("silent") && it.name != "silent.mp4" })
    }

    @Test
    fun theCommandGetsTheFileAsOneArgument() = runBlocking {
        if (!isWindows) return@runBlocking println("SKIPPED: Windows only")
        val certutil = File(System.getenv("SystemRoot"), "System32\\certutil.exe")
        val file = File(dir, "a file & name.bin").apply { writeBytes(ByteArray(1000) { it.toByte() }) }
        val result = CommandTemplate.parse("\"${certutil.path}\" -hashfile {file} SHA256").run(CommandTemplate.values(file), dir)
        assertTrue(result.isSuccess, result.output)
        val expected = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        assertTrue(result.output.lowercase().replace(" ", "").contains(expected), result.output)
    }
}
