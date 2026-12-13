package com.abdownloadmanager.selfupdate

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Hands the verified installer to a helper script that outlives the app: it makes a copy of the installed app, runs the
 * installer, waits until the new version has reported that it started, and puts the copy back if it did not.
 * Files in [folder]: `install.json` (what is being installed), `started.txt` (written by the new version),
 * `result.txt` (written by the helper when it gave up), `helper.log`, `backup`.
 */
class UpdateInstallation(
    private val folder: File,
    private val installFolder: File,
    private val mainExe: String,
    private val helperTimeoutMillis: Long = 30_000,
    private val launchDetached: (executable: File, args: List<String>) -> Unit,
) {
    @Serializable
    private data class Pending(val target: String, val startedAt: Long)

    sealed interface Outcome {
        data object None : Outcome
        data object Updated : Outcome
        data class Failed(val target: String, val reason: String) : Outcome
    }

    private val pendingFile = File(folder, "install.json")
    private val startedFile = File(folder, "started.txt")
    private val helperLog = File(folder, "helper.log")
    private val resultFile = File(folder, "result.txt")

    fun launch(installer: File, target: String) {
        val installedSize = installFolder.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        if (installFolder.usableSpace < installedSize * 2 || folder.usableSpace < installedSize * 2) {
            throw UpdateException("There is not enough free disk space to install the update.")
        }
        startedFile.delete()
        resultFile.delete()
        helperLog.delete()
        val script = File(folder, "install-update.ps1")
        val content = javaClass.getResourceAsStream("/com/abdownloadmanager/updater/myidm-install-update.ps1")!!
        content.use { input -> script.outputStream().use { input.copyTo(it) } }
        pendingFile.writeText(Json.encodeToString(Pending(target, System.currentTimeMillis())))
        val powershell = File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
        try {
            launchDetached(
                powershell, listOf(
                    "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
                    "-File", script.path,
                    "-AppPid", ProcessHandle.current().pid().toString(),
                    "-Installer", installer.path,
                    "-InstallDir", installFolder.path,
                    "-MainExe", mainExe,
                    "-WorkDir", folder.path,
                    "-Target", target,
                )
            )
            // the app must not close before the helper really runs, it is the one that opens the app again
            val deadline = System.currentTimeMillis() + helperTimeoutMillis
            while (!helperLog.exists()) {
                if (System.currentTimeMillis() > deadline) throw UpdateException("The helper did not start.")
                Thread.sleep(100)
            }
        } catch (e: Exception) {
            pendingFile.delete()
            throw UpdateException("The installation could not be started. MyIDM was not changed.", e)
        }
    }

    /** to call once when the app is up; also tells the helper that the new version works */
    fun onAppStarted(currentVersion: String): Outcome {
        if (!pendingFile.exists()) return Outcome.None
        val pending = runCatching { Json.decodeFromString<Pending>(pendingFile.readText()) }.getOrNull()
        if (pending == null) {
            pendingFile.delete()
            return Outcome.None
        }
        if (pending.target == currentVersion) {
            startedFile.writeText(currentVersion)
            pendingFile.delete()
            return Outcome.Updated
        }
        val reason = resultFile.takeIf { it.exists() }?.readText()?.trim()
        // the old version was opened while the helper is still busy: it will be closed and updated in a moment
        if (reason == null && System.currentTimeMillis() - pending.startedAt in 0..BUSY_TIME) return Outcome.None
        pendingFile.delete()
        resultFile.delete()
        return Outcome.Failed(pending.target, reason ?: "The installation was interrupted.")
    }

    private companion object {
        const val BUSY_TIME = 10 * 60 * 1000L
    }
}
