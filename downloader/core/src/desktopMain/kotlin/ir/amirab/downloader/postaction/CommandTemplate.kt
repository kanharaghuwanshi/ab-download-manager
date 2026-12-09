package ir.amirab.downloader.postaction

import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * MyIDM: a command the user wrote in the settings, run after a download (D-035).
 *
 * The template is split into arguments **before** the placeholders are filled in, so a file name is always one argument
 * and can never add options or commands. No shell is used. `"…"` groups words with spaces; a backslash is a normal character
 * (Windows paths). The program itself can't come from a placeholder.
 *
 * Placeholders: `{file}` full path, `{folder}` folder of the file, `{name}` file name.
 */
class CommandTemplate private constructor(val arguments: List<String>) {
    val program get() = arguments.first()

    fun expand(values: Map<String, String>): List<String> {
        val expanded = arguments.mapIndexed { index, argument ->
            if (index == 0) argument else fill(argument, values)
        }
        if (runsThroughCmd(program)) {
            // cmd.exe reads these characters again inside the arguments: a file name with "&" would run another command
            val unsafe = values.values.firstOrNull { value -> value.any { it in CMD_SPECIAL } }
            if (unsafe != null) {
                throw CommandException("a .bat/.cmd command can't be given \"$unsafe\": it has characters cmd.exe treats as commands")
            }
        }
        return expanded
    }

    suspend fun run(values: Map<String, String>, workDir: File, timeout: Duration = 10.minutes): ToolResult {
        val command = expand(values)
        return try {
            ToolProcess.run(command, workDir, timeout)
        } catch (e: java.io.IOException) {
            throw CommandException("can't start ${command.first()}: ${e.message}")
        }
    }

    companion object {
        val PLACEHOLDERS = listOf("{file}", "{folder}", "{name}")
        private val CMD_SPECIAL = setOf('&', '|', '<', '>', '^', '%', '!', '"', '\n', '\r')

        fun values(file: File) = mapOf(
            "{file}" to file.absolutePath,
            "{folder}" to (file.absoluteFile.parentFile?.path ?: ""),
            "{name}" to file.name,
        )

        /** throws [CommandException] when the template can't be used */
        fun parse(template: String): CommandTemplate {
            val arguments = split(template)
            if (arguments.isEmpty()) throw CommandException("the command is empty")
            if (PLACEHOLDERS.any { arguments.first().contains(it) }) {
                throw CommandException("the program can't be a placeholder")
            }
            return CommandTemplate(arguments)
        }

        fun isValid(template: String) = template.isBlank() || runCatching { parse(template) }.isSuccess

        internal fun split(text: String): List<String> {
            val result = mutableListOf<String>()
            val current = StringBuilder()
            var inQuotes = false
            var hasArgument = false
            for (c in text) {
                when {
                    c == '"' -> {
                        inQuotes = !inQuotes
                        hasArgument = true
                    }

                    c.isWhitespace() && !inQuotes -> {
                        if (hasArgument) result.add(current.toString())
                        current.clear()
                        hasArgument = false
                    }

                    else -> {
                        current.append(c)
                        hasArgument = true
                    }
                }
            }
            if (inQuotes) throw CommandException("a quote is not closed")
            if (hasArgument) result.add(current.toString())
            return result
        }

        private fun fill(argument: String, values: Map<String, String>): String {
            var result = argument
            // one pass over the template: a value that contains "{name}" is not filled in again
            val regex = Regex(PLACEHOLDERS.joinToString("|") { Regex.escape(it) })
            result = regex.replace(result) { values[it.value] ?: it.value }
            return result
        }

        private fun runsThroughCmd(program: String): Boolean {
            val name = File(program).name.lowercase()
            return name.endsWith(".bat") || name.endsWith(".cmd") || name == "cmd" || name == "cmd.exe"
        }
    }
}

class CommandException(message: String) : Exception(message)
