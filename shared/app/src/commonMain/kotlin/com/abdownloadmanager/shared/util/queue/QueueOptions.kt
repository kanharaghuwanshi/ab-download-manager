package com.abdownloadmanager.shared.util.queue

import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import ir.amirab.downloader.queue.ScheduleTimes
import ir.amirab.downloader.queue.isEnabled
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** MyIDM: options for all queues, in `config/options/queueOptions.json` */
@Serializable
data class QueueOptions(
    /** for every queue without a schedule of its own; off by default */
    val globalSchedule: ScheduleTimes = ScheduleTimes.default(),
    /** a notification when a queue has nothing more to do */
    val notifyWhenQueueIsDone: Boolean = true,
) {
    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

class QueueOptionsStorage(
    dataStore: DataStore<QueueOptions>,
) : ConfigBaseSettingsByJson<QueueOptions>(dataStore) {
    val globalSchedule = from(Lens(get = { it.globalSchedule }, set = { s, v -> s.copy(globalSchedule = v) }))
    val notifyWhenQueueIsDone =
        from(Lens(get = { it.notifyWhenQueueIsDone }, set = { s, v -> s.copy(notifyWhenQueueIsDone = v) }))

    /** what the queues use: null when it is off */
    val activeGlobalSchedule: StateFlow<ScheduleTimes?> = globalSchedule.mapStateFlow { it.takeIf { times -> times.isEnabled } }
}
