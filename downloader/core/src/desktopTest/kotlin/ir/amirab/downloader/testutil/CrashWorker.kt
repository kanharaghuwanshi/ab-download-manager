package ir.amirab.downloader.testutil

import ir.amirab.downloader.DownloadManagerEvents
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
            val terminal = terminalAsync(id, 60.minutes)
            // diagnostics: every event, and the job status + saved progress every 5 s
            val events = launch {
                manager.listOfJobsEvents.collect { e ->
                    val error = (e as? DownloadManagerEvents.OnJobCanceled)?.e
                    log("event ${e::class.simpleName}" + (error?.let { " error=${describe(it)}" } ?: ""))
                }
            }
            val ticker = launch {
                while (true) {
                    delay(5_000)
                    log("status=${manager.getJobStatusOf(id)} saved=${savedProgress(id)}")
                }
            }
            manager.resume(id)
            println("ID=$id")
            System.out.flush()
            terminal.await().also {
                events.cancel()
                ticker.cancel()
            }
        }
        when (event) {
            is DownloadManagerEvents.OnJobCompleted -> println("DONE")
            is DownloadManagerEvents.OnJobCanceled -> {
                event.e.printStackTrace(System.out)
                println("CANCELED ${describe(event.e)}")
            }
            else -> println("UNEXPECTED $event")
        }
        System.out.flush()
        fixture.close()
        exitProcess(0)
    }

    private fun log(msg: String) {
        println("[${java.time.LocalTime.now()}] $msg")
        System.out.flush()
    }

    /** The exception and its causes on one line. */
    private fun describe(e: Throwable): String =
        generateSequence(e) { it.cause }.take(6).joinToString(" <- ") { "${it::class.qualifiedName}: ${it.message}" }
}
