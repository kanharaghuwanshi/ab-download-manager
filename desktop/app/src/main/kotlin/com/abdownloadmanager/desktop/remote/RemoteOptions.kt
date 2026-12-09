package com.abdownloadmanager.desktop.remote

import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * MyIDM: phone / LAN access (D-036), in `config/options/remoteAccess.json`. Off by default. [token] is created on the
 * first start and only changes when the user asks for a new one.
 */
@Serializable
data class RemoteOptions(
    val enabled: Boolean = false,
    val port: Int = DefaultPort,
    val token: String = "",
) {
    companion object {
        const val DefaultPort = 15152
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

class RemoteOptionsStorage(
    dataStore: DataStore<RemoteOptions>,
) : ConfigBaseSettingsByJson<RemoteOptions>(dataStore) {
    val enabled = from(Lens(get = { it.enabled }, set = { s, v -> s.copy(enabled = v) }))
    val port = from(Lens(get = { it.port }, set = { s, v -> s.copy(port = v) }))
    val token = from(Lens(get = { it.token }, set = { s, v -> s.copy(token = v) }))
}
