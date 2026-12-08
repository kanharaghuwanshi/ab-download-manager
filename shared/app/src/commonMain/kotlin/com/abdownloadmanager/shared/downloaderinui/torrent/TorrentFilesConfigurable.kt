package com.abdownloadmanager.shared.downloaderinui.torrent

import com.abdownloadmanager.shared.ui.configurable.Configurable
import ir.amirab.downloader.downloaditem.torrent.TorrentFile
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * MyIDM: which files of a torrent are downloaded; null = all. [files] is empty until the metadata is known.
 * [sizeText] formats a size with the user's unit.
 */
class TorrentFilesConfigurable(
    backedBy: MutableStateFlow<List<Int>?>,
    val files: StateFlow<List<TorrentFile>>,
    val sizeText: (Long) -> String,
) : Configurable<List<Int>?>(
    title = "Files".asStringSource(),
    description = "The files of the torrent to download".asStringSource(),
    backedBy = backedBy,
    validate = { it == null || it.isNotEmpty() },
    describe = { "".asStringSource() },
) {
    object Key : Configurable.Key

    override fun getKey() = Key

    fun isSelected(selection: List<Int>?, index: Int) = selection == null || index in selection

    /** a selection of all files is stored as null: new files of an edited link are included then */
    fun toggle(index: Int) {
        val all = files.value.map { it.index }
        val current = stateFlow.value ?: all
        val next = if (index in current) current - index else (current + index).sorted()
        set(if (next.toSet() == all.toSet()) null else next)
    }

    fun selectAll(selected: Boolean) {
        if (selected) set(null) else files.value.firstOrNull()?.let { set(listOf(it.index)) }
    }

    fun summary(selection: List<Int>?): StringSource {
        val all = files.value
        if (all.isEmpty()) return "Waiting for the file list…".asStringSource()
        val chosen = all.filter { isSelected(selection, it.index) }
        return "${chosen.size} of ${all.size} · ${sizeText(chosen.sumOf { it.length })}".asStringSource()
    }
}
