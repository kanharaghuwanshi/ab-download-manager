package com.abdownloadmanager.desktop.priority

import kotlinx.coroutines.flow.drop
import com.abdownloadmanager.shared.util.ui.MultiplatformVerticalScrollbar
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.singledownloadpage.createStatusString
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.ui.widget.TransparentIconActionButton
import com.abdownloadmanager.shared.ui.widget.compact.UiProgressBar
import com.abdownloadmanager.shared.util.LocalSpeedUnit
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.LocalContentColor
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.IDownloadMonitor
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.priority.DownloadPriorityManager
import ir.amirab.downloader.utils.ExceptionUtils
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private val priority get() = KoinPlatform.getKoin().get<DownloadPriorityManager>()
private val monitor get() = KoinPlatform.getKoin().get<IDownloadMonitor>()

/** one row, for windows that adapt their size */
val PriorityRowHeight: Dp = 46.dp

/** all unfinished downloads except [excludeId]: the priority list in its order, then the running ones, then the rest */
@Composable
fun rememberOtherDownloads(excludeId: Long? = null): State<List<ProcessingDownloadItemState>> {
    val downloads = remember { monitor.activeDownloadListFlow }.collectAsState()
    val ids = remember { priority.items }.collectAsState()
    return remember(excludeId) {
        derivedStateOf {
            val places = ids.value.withIndex().associate { (index, id) -> id to index }
            downloads.value.filter { it.id != excludeId }.sortedWith(
                compareBy<ProcessingDownloadItemState> { places[it.id] ?: Int.MAX_VALUE }
                    .thenBy { it.status !is DownloadJobStatus.IsActive }
                    .thenByDescending { it.id }
            )
        }
    }
}

/**
 * MyIDM (D-045): unfinished downloads with their place in the priority list. Dragging a row changes its place, one that isn't in
 * the list yet is added there. Used in the progress popup and in the "Priority List" window.
 */
@Composable
fun PriorityDownloadList(
    modifier: Modifier = Modifier,
    excludeId: Long? = null,
) {
    val downloads by rememberOtherDownloads(excludeId)
    val ids by priority.items.collectAsState()
    // while dragging only this copy changes, the downloads follow when the item is dropped
    var dragged by remember { mutableStateOf<List<Long>?>(null) }
    var dropping by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val byId = downloads.associateBy { it.id }
    val shown = dragged?.filter { it in byId } ?: downloads.map { it.id }

    if (shown.isEmpty()) {
        WithContentAlpha(0.6f) {
            Text(
                "No unfinished downloads",
                modifier.fillMaxSize().wrapContentSize(),
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val listState = rememberLazyListState()
    // the list would follow the download that was on top when the order changes; it stays at the top unless the user scrolled
    val isAtTop = remember { booleanArrayOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.drop(1).collect { isScrolling ->
            if (!isScrolling) isAtTop[0] = listState.firstVisibleItemIndex == 0
        }
    }
    val placed = remember { arrayOf(emptyList<Long>()) }
    SideEffect {
        if (placed[0] != shown) {
            placed[0] = shown
            if (isAtTop[0] && dragged == null) listState.requestScrollToItem(0)
        }
    }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        dragged = (dragged ?: shown).toMutableList().apply { add(to.index, removeAt(from.index)) }
    }
    fun drop(id: Long) {
        val order = dragged ?: return
        val before = ids
        if (order != downloads.map { it.id }) priority.insertBefore(id, placeOf(id, order, before))
        // the old order must not flash up before the list has changed
        dropping = scope.launch {
            withTimeoutOrNull(500) { priority.items.first { it != before } }
            dragged = null
        }
    }
    Box(modifier) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            items(shown, key = { it }) { id ->
                ReorderableItem(reorderState, key = id) { isDragging ->
                    PriorityRow(
                        item = byId.getValue(id),
                        place = ids.indexOf(id) + 1,
                        isDragging = isDragging,
                        onDragStarted = {
                            dropping?.cancel()
                            dragged = shown
                        },
                        onDropped = { drop(id) },
                    )
                }
            }
        }
        MultiplatformVerticalScrollbar(
            rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp),
        )
    }
}

/** which download of the priority [list] (may have ones that aren't shown) follows after [id] was dropped in [order] */
internal fun placeOf(id: Long, order: List<Long>, list: List<Long>): Long? {
    val others = list - id
    val index = order.indexOf(id)
    order.drop(index + 1).firstOrNull { it in others }?.let { return it }
    val previous = order.take(index).lastOrNull { it in others } ?: return null
    return others.getOrNull(others.indexOf(previous) + 1)
}

@Composable
private fun ReorderableCollectionItemScope.PriorityRow(
    item: ProcessingDownloadItemState,
    place: Int,
    isDragging: Boolean,
    onDragStarted: () -> Unit,
    onDropped: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp)
    val shape = myShapes.defaultRounded
    val isActive = item.status is DownloadJobStatus.IsActive
    Row(
        Modifier
            .fillMaxWidth()
            .height(PriorityRowHeight)
            .shadow(elevation, shape)
            .clip(shape)
            .background(
                when {
                    isDragging -> (myColors.onBackground / 0.1f).compositeOver(myColors.background)
                    isHovered -> myColors.onBackground / 0.05f
                    else -> Color.Transparent
                }
            )
            .hoverable(interactionSource)
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerHoverIcon(PointerIcon.Hand)
                .draggableHandle(onDragStarted = { onDragStarted() }, onDragStopped = onDropped),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WithContentAlpha(if (isHovered || isDragging) 0.6f else 0.2f) {
                MyIcon(MyIcons.grip, "Drag", Modifier.padding(start = 4.dp).size(12.dp))
            }
            PlaceNumber(place, Modifier.padding(horizontal = 8.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        item.name,
                        Modifier.weight(1f),
                        fontSize = myTextSizes.base,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    StatusText(item, isActive)
                }
                UiProgressBar(
                    progress = (item.percent ?: 0) / 100f,
                    modifier = Modifier.fillMaxWidth(),
                    color = if (isActive) myColors.primary else myColors.onBackground / 0.3f,
                    height = 3.dp,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        if (place > 1) {
            TransparentIconActionButton(
                icon = MyIcons.clear,
                contentDescription = "Remove Priority".asStringSource(),
                contentColor = myColors.onBackground / if (isHovered) 0.7f else 0.3f,
                iconSize = 12.dp,
                onClick = { priority.remove(listOf(item.id)) },
            )
        }
        DownloadFirstButton(item.id, place)
    }
}

@Composable
private fun StatusText(item: ProcessingDownloadItemState, isActive: Boolean) {
    val status = item.status
    val hasFailed = status is DownloadJobStatus.Canceled && !ExceptionUtils.isNormalCancellation(status.e)
    val speed = item.speed.takeIf { status == DownloadJobStatus.Downloading }
        ?.let { convertPositiveSpeedToHumanReadable(it.coerceAtLeast(0), LocalSpeedUnit.current) }
    val text = when {
        speed != null -> speed
        status != DownloadJobStatus.IDLE || item.isWaiting -> createStatusString(item).rememberString()
        item.hasProgress -> "Paused"
        else -> "Not started"
    }
    WithContentAlpha(if (hasFailed || isActive) 0.9f else 0.55f) {
        Text(
            listOfNotNull(item.percent?.let { "$it%" }, text).joinToString("  ·  "),
            color = if (hasFailed) myColors.error else LocalContentColor.current,
            fontSize = myTextSizes.sm,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun PlaceNumber(place: Int, modifier: Modifier) {
    val isFirst = place == 1
    Box(
        modifier
            .size(20.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    isFirst -> myColors.primary
                    place > 1 -> myColors.onBackground / 0.12f
                    else -> Color.Transparent
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (place == 0) {
            Spacer(Modifier.size(6.dp, 1.dp).background(myColors.onBackground / 0.35f))
        } else Text(
            "$place",
            color = if (isFirst) myColors.onPrimary else myColors.onBackground,
            fontSize = myTextSizes.sm,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** one click: before everything else; on the first one it takes the priority away again */
@Composable
fun DownloadFirstButton(
    id: Long,
    place: Int = priority.items.collectAsState().value.indexOf(id) + 1,
) {
    TransparentIconActionButton(
        icon = MyIcons.fast,
        contentDescription = (if (place == 1) "Remove Priority" else "Download First").asStringSource(),
        contentColor = if (place == 1) myColors.primary else myColors.onBackground / 0.6f,
        onClick = { if (place == 1) priority.remove(listOf(id)) else priority.downloadFirst(listOf(id)) },
    )
}
