package ir.amirab.downloader.postaction

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/** MyIDM: the end of a tool's output, enough for an error message */
class ToolResult(val exitCode: Int, val output: String) {
    val isSuccess get() = exitCode == 0
    fun tail(lines: Int = 6) = output.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(lines).joinToString(" | ")
}

class ToolTimeoutException(val tool: String) : Exception("$tool took too long and was stopped")

/**
 * MyIDM: runs an external tool as its own process (D-008): no shell, stdin closed (a tool that asks something gets an end
 * of input instead of waiting forever), output kept up to [maxOutput] chars. The process tree is killed on timeout and when
 * the coroutine is cancelled.
 */
internal object ToolProcess {
    private const val MAX_OUTPUT = 64 * 1024

    suspend fun run(
        command: List<String>,
        workDir: File? = null,
        timeout: Duration,
        environment: Map<String, String> = emptyMap(),
    ): ToolResult = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(command)
            .apply { workDir?.let { directory(it) } }
            .redirectErrorStream(true)
            .redirectInput(ProcessBuilder.Redirect.from(nullFile()))
            .apply { environment().putAll(environment) }
            .start()
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        synchronized(output) {
                            output.append(buffer, 0, n)
                            if (output.length > MAX_OUTPUT) output.delete(0, output.length - MAX_OUTPUT)
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val exit = withTimeoutOrNull(timeout) {
                runInterruptible { process.waitFor() }
            }
            if (exit == null) {
                kill(process)
                throw ToolTimeoutException(File(command.first()).name)
            }
            reader.join(2000)
            ToolResult(exit, synchronized(output) { output.toString() })
        } catch (e: CancellationException) {
            kill(process)
            throw e
        }
    }

    private fun kill(process: Process) {
        process.descendants().forEach { it.destroyForcibly() }
        process.destroyForcibly()
        process.waitFor(5, TimeUnit.SECONDS)
    }

    private fun nullFile() = File(if (isWindows) "NUL" else "/dev/null")

    val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", true)
}
