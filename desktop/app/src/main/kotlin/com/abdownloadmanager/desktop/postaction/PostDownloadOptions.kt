package com.abdownloadmanager.desktop.postaction

import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import ir.amirab.downloader.postaction.ConvertPreset
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** MyIDM: what to do with a file when its download completes (D-035). Everything is off by default. */
@Serializable
data class PostActionSet(
    val extract: Boolean = false,
    val deleteArchive: Boolean = false,
    val convert: ConvertChoice = ConvertChoice.None,
    /** see `CommandTemplate`; empty = no command */
    val command: String = "",
    val openFolder: Boolean = false,
) {
    val isEmpty get() = !extract && convert == ConvertChoice.None && command.isBlank() && !openFolder
}

@Serializable
enum class ConvertChoice(val preset: ConvertPreset?, val title: String) {
    None(null, "Don't convert"),
    Mp3(ConvertPreset.Mp3, "MP3 audio (192 kbit/s)"),
    M4a(ConvertPreset.M4a, "M4A audio (AAC 192 kbit/s)"),
    Mp4(ConvertPreset.Mp4, "MP4 video (H.264 + AAC)"),
}

/**
 * [default] is used for every download; a category in [categories] uses its own set instead. Kept outside the upstream
 * `Category` class (like D-033), in `config/options/postDownloadActions.json`.
 */
@Serializable
data class PostDownloadOptions(
    val default: PostActionSet = PostActionSet(),
    val categories: Map<Long, PostActionSet> = emptyMap(),
) {
    fun forCategory(categoryId: Long?): PostActionSet = categoryId?.let { categories[it] } ?: default

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

class PostDownloadOptionsStorage(
    dataStore: DataStore<PostDownloadOptions>,
) : ConfigBaseSettingsByJson<PostDownloadOptions>(dataStore) {
    val default = from(Lens(get = { it.default }, set = { s, v -> s.copy(default = v) }))
    val categories = from(Lens(get = { it.categories }, set = { s, v -> s.copy(categories = v) }))

    fun current() = PostDownloadOptions(default.value, categories.value)
}
