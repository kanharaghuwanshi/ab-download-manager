package com.abdownloadmanager.desktop.priority

import androidx.compose.foundation.shape.RoundedCornerShape
import com.abdownloadmanager.shared.ui.widget.compact.UiDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.desktop.window.custom.CustomWindow
import com.abdownloadmanager.desktop.window.custom.WindowIcon
import com.abdownloadmanager.desktop.window.custom.rememberWindowController
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import com.abdownloadmanager.shared.util.LocalSpeedUnit
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.monitor.IDownloadMonitor
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.monitor.isFinished
import ir.amirab.downloader.priority.DownloadPriorityManager
import ir.amirab.util.compose.action.MenuItem
import ir.amirab.util.compose.action.buildMenu
import ir.amirab.util.compose.action.simpleAction
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.mp.KoinPlatform

/** MyIDM (D-044): the saved priority list, `config/options/priorityList.json` */
@Serializable
data class PriorityListData(val downloads: List<Long> = emptyList()) {
    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

class PriorityListStorage(
    dataStore: DataStore<PriorityListData>,
) : ConfigBaseSettingsByJson<PriorityListData>(dataStore) {
    val downloads = from(Lens(get = { it.downloads }, set = { s, v -> s.copy(downloads = v) }))
}

private val priority get() = KoinPlatform.getKoin().get<DownloadPriorityManager>()

object PriorityActions {
    val isListOpen = MutableStateFlow(false)

    val openList by lazy {
        simpleAction("Priority List".asStringSource(), MyIcons.fast) { isListOpen.value = true }
    }

    /** in the menu of the selected downloads */
    fun downloadFirst(selections: StateFlow<List<IDownloadItemState>>) = simpleAction(
        title = "Download First".asStringSource(),
        icon = MyIcons.fast,
        checkEnable = selections.mapStateFlow { list -> list.any { !it.isFinished() } },
    ) {
        priority.downloadFirst(unfinished(selections))
    }

    fun menu(selections: StateFlow<List<IDownloadItemState>>): MenuItem.SubMenu = MenuItem.SubMenu(
        title = "Priority".asStringSource(),
        icon = MyIcons.fast,
        items = buildMenu {
            +simpleAction(
                title = "Add to the End of the List".asStringSource(),
                icon = MyIcons.down,
                checkEnable = combineStateFlows(selections, priority.items) { selected, inList ->
                    selected.any { !it.isFinished() && it.id !in inList }
                },
            ) { priority.addToEnd(unfinished(selections)) }
            +simpleAction(
                title = "Remove Priority".asStringSource(),
                icon = MyIcons.clear,
                checkEnable = combineStateFlows(selections, priority.items) { selected, inList ->
                    selected.any { it.id in inList }
                },
            ) { priority.remove(selections.value.map { it.id }) }
            separator()
            +openList
        }
    )

    private fun unfinished(selections: StateFlow<List<IDownloadItemState>>) =
        selections.value.filter { !it.isFinished() }.map { it.id }
}

/** the place in the priority list, in front of the name; nothing for other downloads */
@Composable
fun PriorityBadge(id: Long) {
    val place = priority.items.collectAsState().value.indexOf(id) + 1
    if (place == 0) return
    val isBoosted = priority.boosted.collectAsState().value == id
    Row(
        Modifier
            .padding(end = 6.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (isBoosted) myColors.primary else myColors.onBackground / 0.12f)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (isBoosted) myColors.onPrimary else myColors.onBackground
        MyIcon(MyIcons.fast, "Priority", Modifier.size(10.dp), tint = color)
        Spacer(Modifier.width(2.dp))
        Text("$place", color = color, fontSize = myTextSizes.sm, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun PriorityListWindow() {
    val isOpen by PriorityActions.isListOpen.collectAsState()
    if (!isOpen) return
    CustomWindow(
        state = rememberWindowState(
            initialBoundsProvider = WindowBoundsProvider(
                sizeProvider = WindowSizeProvider.Fixed(DpSize(480.dp, 440.dp)),
                positionProvider = WindowPositionProvider.CenteredOnScreen,
            )
        ),
        onCloseRequest = { PriorityActions.isListOpen.value = false },
        windowController = rememberWindowController(title = "Priority List"),
        minSize = DpSize(340.dp, 260.dp),
    ) {
        WindowIcon(MyIcons.appIcon)
        PriorityList()
    }
}

@Composable
private fun PriorityList() {
    Column(Modifier.fillMaxSize()) {
        WithContentAlpha(0.65f) {
            Text(
                "The first one gets most of the connections, the others go on slowly. " +
                        "When it is finished the next one starts. Drag a download to its place.",
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                fontSize = myTextSizes.sm,
            )
        }
        UiDivider()
        PriorityDownloadList(Modifier.weight(1f).fillMaxWidth())
    }
}
