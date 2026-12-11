package com.abdownloadmanager.desktop.pagebutton

import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import com.abdownloadmanager.shared.util.asToggledStringSource
import ir.amirab.util.compose.asStringSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * MyIDM (D-040): options for downloads that come from the download buttons the browser extension puts on page items
 * (video thumbnails, video players, file links). Kept in `config/options/pageButtonOptions.json`.
 */
@Serializable
data class PageButtonOptions(
    /** false = add and start such downloads at once, without the Add Download window */
    val showAddDialog: Boolean = true,
) {
    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

class PageButtonOptionsStorage(
    dataStore: DataStore<PageButtonOptions>,
) : ConfigBaseSettingsByJson<PageButtonOptions>(dataStore) {
    val showAddDialog = from(Lens(get = { it.showAddDialog }, set = { s, v -> s.copy(showAddDialog = v) }))
}

object PageButtonSettingsUi {
    fun showAddDialog(storage: PageButtonOptionsStorage) = BooleanConfigurable(
        title = "Show the Add Download window for page buttons".asStringSource(),
        description = ("When you click a download button that the extension puts on a page (a video thumbnail, " +
                "a player, a file link). Off: the download is added and started at once.").asStringSource(),
        backedBy = storage.showAddDialog,
        describe = { it.asToggledStringSource() },
    )
}
