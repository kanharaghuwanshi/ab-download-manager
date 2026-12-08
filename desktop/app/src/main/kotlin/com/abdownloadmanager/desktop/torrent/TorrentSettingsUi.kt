package com.abdownloadmanager.desktop.torrent

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.FloatConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.IntConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import ir.amirab.downloader.torrent.TorrentSettings
import com.abdownloadmanager.shared.ui.configurable.item.ToggleableSpeedLimitConfigurable
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import com.abdownloadmanager.shared.util.asToggledStringSource
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import java.util.Locale

/** MyIDM: the "Torrent" group in Settings > Download Engine */
object TorrentSettingsUi {
    fun group(storage: TorrentOptionsStorage, units: SizeAndSpeedUnitProvider, scope: CoroutineScope): ConfigurableGroup {
        val linkHandler = MutableStateFlow(TorrentLinkHandler.isRegistered.value)
        linkHandler.drop(1).onEach { wanted ->
            TorrentLinkHandler.setRegistered(wanted)
            // shows what really is in the registry
            linkHandler.value = TorrentLinkHandler.isRegistered.value
        }.launchIn(scope)
        return ConfigurableGroup(
            groupTitle = MutableStateFlow("Torrent".asStringSource()),
            nestedConfigurable = listOf(
                BooleanConfigurable(
                    title = "Open magnet links and .torrent files with this app".asStringSource(),
                    description = ("Windows asks this app for magnet links in the browser and for .torrent files. A choice " +
                            "made in Windows' Default apps comes first.").asStringSource(),
                    backedBy = linkHandler,
                    describe = { it.asToggledStringSource() },
                    visible = MutableStateFlow(TorrentLinkHandler.isAvailable),
                ),
                FloatConfigurable(
                    title = "Seed ratio".asStringSource(),
                    description = "Seeding stops when this much has been uploaded for each downloaded byte".asStringSource(),
                    backedBy = storage.seedRatio,
                    range = 0f..100f,
                    describe = { String.format(Locale.ROOT, "%.1f", it).asStringSource() },
                ),
                IntConfigurable(
                    title = "Seeding time (minutes)".asStringSource(),
                    description = "Seeding stops after this time at the latest; 0 = no seeding".asStringSource(),
                    backedBy = storage.seedMinutes,
                    range = 0..10_000,
                    describe = { (if (it == 0) "no seeding" else "$it min").asStringSource() },
                ),
                ToggleableSpeedLimitConfigurable(
                    title = "Upload limit".asStringSource(),
                    description = "For each torrent".asStringSource(),
                    backedBy = storage.maxUploadSpeed,
                    describe = {
                        if (it == 0L) Res.string.unlimited.asStringSource()
                        else convertPositiveSpeedToHumanReadable(it, units.speedUnit.value).asStringSource()
                    },
                ),
                BooleanConfigurable(
                    title = "DHT".asStringSource(),
                    description = ("Finds peers without a tracker, most magnet links need it. Takes effect when aria2 " +
                            "starts again (restart the app).").asStringSource(),
                    backedBy = storage.enableDht,
                    describe = { it.asToggledStringSource() },
                ),
                StringConfigurable(
                    title = "Extra trackers".asStringSource(),
                    description = ("Also used for public torrents and magnet links (never for private torrents). Helps " +
                            "when a torrent's own tracker is blocked. Separate them with spaces; empty = none.").asStringSource(),
                    backedBy = storage.extraTrackers,
                    validate = { text ->
                        TorrentOptions.splitTrackers(text).all { TorrentSettings.isTrackerUrl(it) }
                    },
                    describe = { text ->
                        val count = TorrentOptions.splitTrackers(text).size
                        (if (count == 0) "none" else "$count tracker(s)").asStringSource()
                    },
                ),
            ),
        )
    }
}
