package com.abdownloadmanager.desktop.utils

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant

/**
 * MyIDM: our build keeps its data in its own folder (`.myidm`), apart from upstream AB's `.abdm` (D-037).
 * The first time that folder is missing, the old `.abdm` is copied into it once, so the downloads list,
 * settings, queues and tools come along. The old folder is never changed or deleted.
 *
 * The copy goes to a temporary folder first and is renamed at the end: a crash in the middle leaves no
 * half-copied data folder (the next start tries again). Two processes starting at the same time
 * (app + native messaging host) each copy on their own; the first rename wins.
 */
object LegacyDataDirMigration {
    const val LEGACY_DIR_NAME = ".abdm"
    const val MARKER_FILE = "migrated-from-abdm.txt"

    /** Files that belong to a running app or are made again at start. Paths relative to the data folder, with '/'. */
    private val skipped = listOf(
        "config/app.lock",
        "config/app.port",
        "config/native_messaging", // holds the old exe path; written again at start
        "system/log",
        "system/update", // downloaded upstream updates (our updater is off)
    )

    fun migrateIfNeeded(target: File, legacy: File = File(target.parentFile, LEGACY_DIR_NAME)): Boolean {
        if (target.name == legacy.name) return false
        if (target.exists() || !legacy.isDirectory) return false
        val temp = File(target.parentFile, "${target.name}.migrating-${ProcessHandle.current().pid()}")
        return try {
            temp.deleteRecursively()
            copyTree(legacy, temp)
            File(temp, "system").mkdirs()
            File(temp, "system/$MARKER_FILE").writeText(
                "Copied from ${legacy.path} at ${Instant.now()}\n"
            )
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath())
            }
            System.err.println("MyIDM: copied data from ${legacy.path} to ${target.path}")
            true
        } catch (e: Exception) {
            // another process won the rename, or the copy failed: start with whatever the target is now
            System.err.println("MyIDM: data folder copy from ${legacy.path} not done: $e")
            temp.deleteRecursively()
            false
        }
    }

    private fun copyTree(from: File, to: File) {
        val root = from.toPath()
        from.walkTopDown()
            .onEnter { dir -> !isSkipped(root.relativize(dir.toPath()).toString()) }
            .forEach { file ->
                val relative = root.relativize(file.toPath()).toString()
                if (isSkipped(relative)) return@forEach
                val dest = File(to, relative)
                if (file.isDirectory) {
                    dest.mkdirs()
                } else {
                    dest.parentFile.mkdirs()
                    Files.copy(file.toPath(), dest.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
                }
            }
    }

    private fun isSkipped(relative: String): Boolean {
        val path = relative.replace('\\', '/')
        if (path.isEmpty()) return false
        return skipped.any { path == it || path.startsWith("$it/") }
    }
}
