package ir.amirab.downloader.testutil

import ir.amirab.downloader.DownloadManagerEvents
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.minutes

/**
 * Runs the engine in a separate JVM so a test can kill it hard (no shutdown hooks, no final save) and
 * restart it on the same data folder.
 *
 * Usage: `CrashWorker <root> add <url> <name> <connections>` or `CrashWorker <root> resume`.
 * Prints `ID=<id>` once the download is running and `DONE` / `CANCELED <error>` at the end.
 */
object CrashWorker {
    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        val root = File(args[0])
        val fixture = EngineFixture(root).boot()
        val id = when (args[1]) {
            "add" -> fixture.add(args[2], args[3], connections = args[4].toInt())
            "resume" -> fixture.manager.getDownloadList().single().id
            else -> error("unknown mode ${args[1]}")
        }
        val event = with(fixture) {
            val terminal = terminalAsync(id, 10.minutes)
            manager.resume(id)
            println("ID=$id")
            System.out.flush()
            terminal.await()
        }
        when (event) {
            is DownloadManagerEvents.OnJobCompleted -> println("DONE")
            is DownloadManagerEvents.OnJobCanceled -> println("CANCELED ${event.e}")
            else -> println("UNEXPECTED $event")
        }
        System.out.flush()
        fixture.close()
        exitProcess(0)
    }
}
