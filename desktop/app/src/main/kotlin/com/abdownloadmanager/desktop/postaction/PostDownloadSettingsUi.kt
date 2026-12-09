package com.abdownloadmanager.desktop.postaction

import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.util.asToggledStringSource
import com.abdownloadmanager.shared.util.category.Category
import ir.amirab.downloader.postaction.ArchiveExtractor
import ir.amirab.downloader.postaction.CommandTemplate
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/** MyIDM: Settings > After Download (D-035) */
object PostDownloadSettingsUi {
    /**
     * The fields of one [PostActionSet]. [read]/[write] give the set that is edited; [reload] shows another one (the
     * category selector) without writing anything.
     */
    private class SetEditor(
        private val read: () -> PostActionSet,
        private val write: (PostActionSet) -> Unit,
        scope: CoroutineScope,
    ) {
        private var loading = false
        val extract = MutableStateFlow(false)
        val deleteArchive = MutableStateFlow(false)
        val convert = MutableStateFlow(ConvertChoice.None)
        val command = MutableStateFlow("")
        val openFolder = MutableStateFlow(false)

        init {
            reload()
            combine(extract, deleteArchive, convert, command, openFolder) { e, d, c, cmd, o ->
                PostActionSet(extract = e, deleteArchive = d, convert = c, command = cmd, openFolder = o)
            }.onEach { edited ->
                if (!loading && edited != read() && CommandTemplate.isValid(edited.command)) write(edited)
            }.launchIn(scope)
        }

        fun reload() {
            loading = true
            val set = read()
            extract.value = set.extract
            deleteArchive.value = set.deleteArchive
            convert.value = set.convert
            command.value = set.command
            openFolder.value = set.openFolder
            loading = false
        }

        fun configurables(visible: StateFlow<Boolean>, extractor: String?): List<Configurable<*>> = listOf(
            BooleanConfigurable(
                title = "Extract archives".asStringSource(),
                description = ("zip, 7z, rar, tar.gz… into a folder next to the archive. Uses " +
                        (extractor ?: "7-Zip or Windows' tar (none found)") +
                        ". Archives in several parts need 7-Zip; archives with a password are not supported yet.")
                    .asStringSource(),
                backedBy = extract,
                describe = { it.asToggledStringSource() },
                visible = visible,
            ),
            BooleanConfigurable(
                title = "Delete the archive after extracting".asStringSource(),
                description = "Only when extracting worked; the other parts of the archive too".asStringSource(),
                backedBy = deleteArchive,
                describe = { it.asToggledStringSource() },
                enabled = extract,
                visible = visible,
            ),
            EnumConfigurable(
                title = "Convert media with FFmpeg".asStringSource(),
                description = "Audio and video files; the original file is kept".asStringSource(),
                backedBy = convert,
                itemTitle = { it.title.asStringSource() },
                possibleValues = ConvertChoice.entries.toList(),
                visible = visible,
            ),
            StringConfigurable(
                title = "Run a command".asStringSource(),
                description = ("Program and arguments, e.g. \"C:\\Tools\\scan.exe\" --file {file}. " +
                        "{file} = the downloaded file, {folder} = its folder, {name} = its name. " +
                        "No shell; stopped after 10 minutes. Empty = nothing.").asStringSource(),
                backedBy = command,
                validate = { CommandTemplate.isValid(it) },
                describe = { (if (it.isBlank()) "none" else "set").asStringSource() },
                visible = visible,
            ),
            BooleanConfigurable(
                title = "Open the folder".asStringSource(),
                description = "Opens the extracted folder, or the folder of the file".asStringSource(),
                backedBy = openFolder,
                describe = { it.asToggledStringSource() },
                visible = visible,
            ),
        )
    }

    fun groups(
        storage: PostDownloadOptionsStorage,
        categories: List<Category>,
        scope: CoroutineScope,
    ): List<ConfigurableGroup> {
        val extractor = ArchiveExtractor({ null }).toolName()
        val defaultEditor = SetEditor(
            read = { storage.default.value },
            write = { storage.default.value = it },
            scope = scope,
        )
        val always = MutableStateFlow(true)
        val result = mutableListOf(
            ConfigurableGroup(
                groupTitle = MutableStateFlow("For every download".asStringSource()),
                nestedConfigurable = defaultEditor.configurables(always, extractor),
            )
        )
        if (categories.isEmpty()) return result

        val selected = MutableStateFlow(categories.first().id)
        val ownSet = MutableStateFlow(false)
        val categoryEditor = SetEditor(
            read = { storage.categories.value[selected.value] ?: storage.default.value },
            write = { set ->
                if (ownSet.value) storage.categories.value = storage.categories.value + (selected.value to set)
            },
            scope = scope,
        )
        fun showSelected() {
            ownSet.value = selected.value in storage.categories.value
            categoryEditor.reload()
        }
        showSelected()
        selected.onEach { showSelected() }.launchIn(scope)
        ownSet.onEach { own ->
            val id = selected.value
            val saved = storage.categories.value
            if (own && id !in saved) {
                // starts as a copy of the default set
                storage.categories.value = saved + (id to storage.default.value)
                categoryEditor.reload()
            } else if (!own && id in saved) {
                storage.categories.value = saved - id
                categoryEditor.reload()
            }
        }.launchIn(scope)
        val names = categories.associate { it.id to it.name }
        result += ConfigurableGroup(
            groupTitle = MutableStateFlow("For a category".asStringSource()),
            nestedConfigurable = listOf(
                EnumConfigurable(
                    title = "Category".asStringSource(),
                    description = "Downloads in this category".asStringSource(),
                    backedBy = selected,
                    itemTitle = { (names[it] ?: "?").asStringSource() },
                    possibleValues = categories.map { it.id },
                ),
                BooleanConfigurable(
                    title = "Own actions for this category".asStringSource(),
                    description = "Off: the category uses \"For every download\"".asStringSource(),
                    backedBy = ownSet,
                    describe = { it.asToggledStringSource() },
                ),
            ) + categoryEditor.configurables(ownSet, extractor),
        )
        return result
    }
}
