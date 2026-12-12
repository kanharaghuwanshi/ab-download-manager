package com.abdownloadmanager.desktop.priority

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import com.abdownloadmanager.shared.ui.widget.IconActionButton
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
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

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
            .clip(myShapes.defaultRounded)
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
                sizeProvider = WindowSizeProvider.Fixed(DpSize(460.dp, 440.dp)),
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
    val monitor = remember { KoinPlatform.getKoin().get<IDownloadMonitor>() }
    val ids by priority.items.collectAsState()
    val boosted by priority.boosted.collectAsState()
    val downloads by monitor.activeDownloadListFlow.collectAsState()
    // while dragging only this copy changes, the downloads follow when the item is dropped
    var order by remember { mutableStateOf(ids) }
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(ids, isDragging) { if (!isDragging) order = ids }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        WithContentAlpha(0.65f) {
            Text(
                "The first one gets most of the connections, the other downloads go on slowly. " +
                        "When it is finished the next one starts. Drag to change the order.",
                fontSize = myTextSizes.base,
            )
        }
        Spacer(Modifier.height(10.dp))
        if (order.isEmpty()) {
            WithContentAlpha(0.65f) {
                Text(
                    "The list is empty.\nRight-click a download and choose \"Download First\".",
                    Modifier.fillMaxSize().wrapContentSize(),
                    textAlign = TextAlign.Center,
                )
            }
            return@Column
        }
        val listState = rememberLazyListState()
        val reorderState = rememberReorderableLazyListState(listState) { from, to ->
            order = order.toMutableList().apply { add(to.index, removeAt(from.index)) }
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(order, key = { _, id -> id }) { index, id ->
                ReorderableItem(reorderState, key = id) {
                    PriorityRow(
                        place = index + 1,
                        item = downloads.find { it.id == id },
                        isBoosted = id == boosted,
                        modifier = Modifier.draggableHandle(
                            onDragStarted = { isDragging = true },
                            onDragStopped = {
                                priority.setOrder(order)
                                isDragging = false
                            },
                        ),
                        onFirst = { priority.downloadFirst(listOf(id)) },
                        onRemove = { priority.remove(listOf(id)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PriorityRow(
    place: Int,
    item: ProcessingDownloadItemState?,
    isBoosted: Boolean,
    modifier: Modifier,
    onFirst: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(myShapes.defaultRounded)
            .background(if (isBoosted) myColors.primary / 0.18f else myColors.onBackground / 0.06f)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            WithContentAlpha(0.5f) { MyIcon(MyIcons.grip, "Drag", Modifier.size(14.dp)) }
            Text(
                "$place",
                Modifier.width(28.dp),
                fontWeight = FontWeight.Bold,
                fontSize = myTextSizes.lg,
                textAlign = TextAlign.Center,
            )
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(item?.name ?: "…", fontSize = myTextSizes.base, maxLines = 1, overflow = TextOverflow.Ellipsis)
                WithContentAlpha(0.65f) {
                    Text(statusOf(item), fontSize = myTextSizes.sm, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        IconActionButton(MyIcons.up, "Download First".asStringSource(), enabled = !isBoosted, onClick = onFirst)
        Spacer(Modifier.width(4.dp))
        IconActionButton(MyIcons.clear, "Remove Priority".asStringSource(), onClick = onRemove)
    }
}

@Composable
private fun statusOf(item: ProcessingDownloadItemState?): String {
    if (item == null) return ""
    val status = when {
        item.status is DownloadJobStatus.Retrying -> "Retrying"
        item.status is DownloadJobStatus.IsActive ->
            convertPositiveSpeedToHumanReadable(item.speed.coerceAtLeast(0), LocalSpeedUnit.current)

        item.hasProgress -> "Paused"
        else -> "Not started"
    }
    return listOfNotNull(item.percent?.let { "$it%" }, status).joinToString("  ·  ")
}
