package com.abdownloadmanager.desktop.torrent

import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import ir.amirab.downloader.torrent.TorrentSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** MyIDM: torrent options, in `config/options/torrentOptions.json` */
@Serializable
data class TorrentOptions(
    /** seeding stops at this upload/download ratio … */
    val seedRatio: Float = 1.0f,
    /** … or after this time; 0 = no seeding */
    val seedMinutes: Int = 30,
    /** per torrent, bytes per second, 0 = no limit */
    val maxUploadSpeed: Long = 0,
    /** finds peers without a tracker; needed by most magnet links */
    val enableDht: Boolean = true,
    /** separated by spaces or commas; only for public torrents and magnet links */
    val extraTrackers: String = TorrentSettings.DEFAULT_TRACKERS.joinToString(" "),
) {
    fun toSettings() = TorrentSettings(
        seedRatio = seedRatio.toDouble(),
        seedMinutes = seedMinutes,
        maxUploadSpeed = maxUploadSpeed,
        enableDht = enableDht,
        extraTrackers = splitTrackers(extraTrackers),
    )

    companion object {
        fun splitTrackers(text: String) = text.split(Regex("[\\s,]+")).filter { it.isNotBlank() }

        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

class TorrentOptionsStorage(
    dataStore: DataStore<TorrentOptions>,
) : ConfigBaseSettingsByJson<TorrentOptions>(dataStore) {
    val seedRatio = from(Lens(get = { it.seedRatio }, set = { s, v -> s.copy(seedRatio = v) }))
    val seedMinutes = from(Lens(get = { it.seedMinutes }, set = { s, v -> s.copy(seedMinutes = v) }))
    val maxUploadSpeed = from(Lens(get = { it.maxUploadSpeed }, set = { s, v -> s.copy(maxUploadSpeed = v) }))
    val enableDht = from(Lens(get = { it.enableDht }, set = { s, v -> s.copy(enableDht = v) }))
    val extraTrackers = from(Lens(get = { it.extraTrackers }, set = { s, v -> s.copy(extraTrackers = v) }))

    fun current() = TorrentOptions(
        seedRatio.value, seedMinutes.value, maxUploadSpeed.value, enableDht.value, extraTrackers.value,
    )
}
