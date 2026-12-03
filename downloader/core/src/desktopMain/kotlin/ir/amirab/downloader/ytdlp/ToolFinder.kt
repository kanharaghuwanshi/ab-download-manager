package ir.amirab.downloader.ytdlp

import java.io.File

/** MyIDM: finds external tools in the app's tools folder, then in absolute PATH folders (never the working directory, D-020) */
internal object ToolFinder {
    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", true)

    fun executableName(tool: String) = if (isWindows) "$tool.exe" else tool

    fun inFolder(folder: File?, tool: String): File? =
        folder?.let { File(it, executableName(tool)) }?.takeIf { it.isAbsolute && it.isFile }

    fun onPath(tool: String): File? = System.getenv("PATH").orEmpty()
        .split(File.pathSeparatorChar)
        .filter { it.isNotBlank() }
        .map { File(it.trim('"')) }
        .filter { it.isAbsolute }
        .firstNotNullOfOrNull { inFolder(it, tool) }

    fun find(folder: File?, tool: String): File? = inFolder(folder, tool) ?: onPath(tool)
}
