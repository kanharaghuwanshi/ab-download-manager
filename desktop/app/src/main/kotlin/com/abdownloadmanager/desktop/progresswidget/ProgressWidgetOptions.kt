package com.abdownloadmanager.desktop.progresswidget

import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import com.abdownloadmanager.shared.util.asToggledStringSource
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [width] x [height] in dp */
@Serializable
enum class ProgressWidgetTemplate(val title: String, val width: Int, val height: Int) {
    Bar("Bar", 320, 64),
    Pill("Pill", 200, 36),
    Ring("Ring", 108, 108),
    Speedometer("Speedometer", 180, 126),
    Graph("Speed graph", 290, 104),
}

/** MyIDM (D-043): the small floating window while something downloads. `config/options/progressWidget.json` */
@Serializable
data class ProgressWidgetOptions(
    val enabled: Boolean = true,
    val template: ProgressWidgetTemplate = ProgressWidgetTemplate.Bar,
    val opacityPercent: Int = 100,
    /** top left corner on the screen; null = bottom right corner of the main screen */
    val position: Position? = null,
) {
    @Serializable
    data class Position(val x: Int, val y: Int)

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
        }
    }
}

class ProgressWidgetOptionsStorage(
    dataStore: DataStore<ProgressWidgetOptions>,
) : ConfigBaseSettingsByJson<ProgressWidgetOptions>(dataStore) {
    val enabled = from(Lens(get = { it.enabled }, set = { s, v -> s.copy(enabled = v) }))
    val template = from(Lens(get = { it.template }, set = { s, v -> s.copy(template = v) }))
    val opacityPercent = from(Lens(get = { it.opacityPercent }, set = { s, v -> s.copy(opacityPercent = v) }))
    val position = from(Lens(get = { it.position }, set = { s, v -> s.copy(position = v) }))
}

object ProgressWidgetSettingsUi {
    fun group(storage: ProgressWidgetOptionsStorage) = ConfigurableGroup(
        groupTitle = MutableStateFlow("Floating progress widget".asStringSource()),
        mainConfigurable = BooleanConfigurable(
            title = "Show a floating widget while downloading".asStringSource(),
            description = ("A small window on top of the others with progress and speed. Drag it anywhere, pause or " +
                    "resume from it, open its arrow for the details of each file, right-click for more.").asStringSource(),
            backedBy = storage.enabled,
            describe = { it.asToggledStringSource() },
        ),
        nestedVisible = storage.enabled,
        nestedConfigurable = listOf(
            EnumConfigurable(
                title = "Widget template".asStringSource(),
                description = "A preview is shown for a few seconds when you change it".asStringSource(),
                backedBy = storage.template,
                itemTitle = { it.title.asStringSource() },
                possibleValues = ProgressWidgetTemplate.entries,
            ),
            EnumConfigurable(
                title = "Widget opacity".asStringSource(),
                description = "Lower values let the window behind it show through".asStringSource(),
                backedBy = storage.opacityPercent,
                itemTitle = { "$it%".asStringSource() },
                possibleValues = listOf(100, 90, 80, 70, 60, 50),
            ),
        ),
    )
}
