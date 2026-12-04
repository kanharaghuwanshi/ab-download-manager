package com.abdownloadmanager.shared.util.mirrors

/**
 * MyIDM: mirrors are typed in one text field, separated by spaces, commas or new lines.
 */
object MirrorLinks {
    fun parse(text: String): List<String>? {
        return text.split(Regex("[\\s,]+"))
            .map { it.trim() }
            .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
            .distinct()
            .ifEmpty { null }
    }

    fun format(mirrors: List<String>?): String = mirrors.orEmpty().joinToString(" ")
}
