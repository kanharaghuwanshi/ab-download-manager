package com.abdownloadmanager.desktop.pages.singleDownloadPage

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.ScrollState
import com.abdownloadmanager.desktop.pages.singleDownloadPage.SingleDownloadPageSections.Connections
import com.abdownloadmanager.shared.util.*
import com.abdownloadmanager.shared.singledownloadpage.createStatusStringWithReason
import com.abdownloadmanager.shared.ui.widget.menu.custom.MyDropDown
import com.abdownloadmanager.shared.ui.widget.compact.*
import com.abdownloadmanager.desktop.priority.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.abdownloadmanager.desktop.pages.singleDownloadPage.SingleDownloadPageSections.*
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.singledownloadpage.SingleDownloadPagePropertyItem
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.RenderConfigurable
import com.abdownloadmanager.shared.ui.widget.*
import com.abdownloadmanager.shared.ui.widget.table.customtable.CellSize
import com.abdownloadmanager.shared.ui.widget.table.customtable.Table
import com.abdownloadmanager.shared.ui.widget.table.customtable.TableCell
import com.abdownloadmanager.shared.ui.widget.table.customtable.TableState
import com.abdownloadmanager.shared.util.LocalSizeUnit
import com.abdownloadmanager.shared.util.convertPositiveSizeToHumanReadable
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.ui.*
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.*
import ir.amirab.downloader.part.PartDownloadStatus
import ir.amirab.downloader.utils.ExceptionUtils
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource

enum class SingleDownloadPageSections(
    val title: StringSource,
    val icon: IconSource,
) {
    Info(
        Res.string.info.asStringSource(),
        MyIcons.info
    ),
    Settings(
        Res.string.speed.asStringSource(),
        MyIcons.fast,
    ),
    OnCompletion(
        Res.string.on_completion.asStringSource(),
        MyIcons.flag
    ),
    Connections(
        Res.string.parts_info.asStringSource(),
        MyIcons.network
    ),
}

private val tabs = entries.toList()

/** MyIDM (D-045): heights the window is made of, without its title bar */
internal val ProgressSummaryHeight = 150.dp
internal val OtherDownloadsHeaderHeight = 34.dp

@Composable
fun ProgressDownloadPage(
    singleDownloadComponent: DesktopSingleDownloadComponent,
    itemState: ProcessingDownloadItemState,
) {
    val showDetails by singleDownloadComponent.showPartInfo.collectAsState()
    val errorReason by singleDownloadComponent.lastError.collectAsState()
    val sizing = LocalSingleDownloadPageSizing.current
    val others by rememberOtherDownloads(excludeId = itemState.id)

    LaunchedEffect(sizing.resizingPartInfo) {
        if (sizing.partInfoHeight <= 80.dp) {
            singleDownloadComponent.setShowPartInfo(false)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(ProgressSummaryHeight)
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            RenderTitle(singleDownloadComponent, itemState, errorReason)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RenderProgressBar(itemState)
                RenderNumbers(itemState)
            }
            RenderActions(
                itemState = itemState,
                component = singleDownloadComponent,
                showDetails = showDetails,
                errorReason = errorReason,
            )
        }
        if (showDetails) {
            Column(Modifier.height(sizing.partInfoHeight.coerceAtLeast(0.dp))) {
                UiDivider()
                RenderDetails(Modifier.weight(1f), singleDownloadComponent, itemState)
                val handleInteraction = remember { MutableInteractionSource() }
                val isResizing by handleInteraction.collectIsDraggedAsState()
                LaunchedEffect(isResizing) { sizing.resizingPartInfo = isResizing }
                Handle(
                    Modifier.fillMaxWidth().height(8.dp),
                    orientation = Orientation.Vertical,
                    interactionSource = handleInteraction,
                ) {
                    sizing.partInfoHeight += it
                }
            }
        }
        if (others.isNotEmpty()) {
            UiDivider()
            Row(
                Modifier.fillMaxWidth().height(OtherDownloadsHeaderHeight - 1.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Other downloads", fontSize = myTextSizes.sm, fontWeight = FontWeight.Medium)
                UiBadge("${others.size}")
                Spacer(Modifier.weight(1f))
                WithContentAlpha(0.5f) {
                    Text("Drag to change the priority", fontSize = myTextSizes.sm, maxLines = 1)
                }
            }
            PriorityDownloadList(Modifier.weight(1f).fillMaxWidth(), excludeId = itemState.id)
        }
    }
}

@Composable
private fun RenderTitle(
    component: DesktopSingleDownloadComponent,
    itemState: ProcessingDownloadItemState,
    errorReason: DownloadErrorReason?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MyIcon(component.fileIconProvider.rememberIcon(itemState.name), null, Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                itemState.name,
                fontWeight = FontWeight.Medium,
                fontSize = myTextSizes.base,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val status = itemState.status
            val hasFailed = status is DownloadJobStatus.Canceled && !ExceptionUtils.isNormalCancellation(status.e)
            WithContentAlpha(if (hasFailed) 1f else 0.6f) {
                Text(
                    createStatusStringWithReason(itemState, errorReason).rememberString(),
                    color = if (hasFailed) myColors.error else LocalContentColor.current,
                    fontSize = myTextSizes.sm,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        PriorityBadge(itemState.id)
        Text(
            itemState.percent?.let { "$it%" }.orEmpty(),
            fontSize = myTextSizes.xl,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** size on the left, speed and time on the right */
@Composable
private fun RenderNumbers(itemState: ProcessingDownloadItemState) {
    val sizeUnit = LocalSizeUnit.current
    val done = convertPositiveSizeToHumanReadable(itemState.progress, sizeUnit).rememberString()
    val total = itemState.contentLength.takeIf { it > 0 }
        ?.let { convertPositiveSizeToHumanReadable(it, sizeUnit).rememberString() }
    val isActive = itemState.status is DownloadJobStatus.IsActive
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WithContentAlpha(0.7f) {
            Text(listOfNotNull(done, total).joinToString(" / "), fontSize = myTextSizes.sm, maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        if (isActive) {
            val timeLeft = itemState.remainingTime?.let { convertTimeRemainingToHumanReadable(it, TimeNames.ShortNames) }
            WithContentAlpha(0.7f) {
                if (!timeLeft.isNullOrBlank()) Text("$timeLeft  ·  ", fontSize = myTextSizes.sm, maxLines = 1)
            }
            Text(
                convertPositiveSpeedToHumanReadable(itemState.speed.coerceAtLeast(0), LocalSpeedUnit.current),
                fontSize = myTextSizes.sm,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RenderDetails(
    modifier: Modifier,
    component: DesktopSingleDownloadComponent,
    itemState: ProcessingDownloadItemState,
) {
    var selectedTab by remember { mutableStateOf(Info) }
    val horizontalPadding = 16.dp
    Column(modifier) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            MyTabRow {
                for (tab in tabs) {
                    MyTab(
                        selected = tab == selectedTab,
                        onClick = { selectedTab = tab },
                        icon = tab.icon,
                        title = tab.title,
                    )
                }
            }
        }
        if (selectedTab == Connections) {
            RenderPartInfo(Modifier.weight(1f), itemState, horizontalPadding)
        } else {
            val scrollState = remember(selectedTab) { ScrollState(0) }
            Box(Modifier.weight(1f)) {
                Box(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                    val paddingForScrollbar = Modifier.padding(end = 12.dp)
                    when (selectedTab) {
                        Info, Connections -> RenderInfo(Modifier, horizontalPadding, component)
                        Settings -> RenderSettings(paddingForScrollbar, horizontalPadding, component)
                        OnCompletion -> RenderOnCompletion(paddingForScrollbar, horizontalPadding, component)
                    }
                }
                MultiplatformVerticalScrollbar(
                    adapter = rememberScrollbarAdapter(scrollState),
                    modifier = Modifier.matchParentSize().wrapContentWidth(Alignment.End),
                )
            }
        }
    }
}


@Composable
private fun RenderSettings(
    modifier: Modifier,
    horizontalPadding: Dp,
    singleDownloadComponent: DesktopSingleDownloadComponent,
) {
    Column(modifier) {
        for (configurable in singleDownloadComponent.settings) {
            RenderConfigurable(
                configurable,
                ConfigurableUiProps(
                    modifier = Modifier
                        // I'm using Configurable object which their renderer by default uses 8.dp, we want 16.dp, so I only add 8.dp here 16-8 == 8
                        // I may improve this later
                        .padding(horizontal = (horizontalPadding - 8.dp).coerceAtLeast(0.dp))
                )
            )
        }
    }
}

@Composable
private fun RenderOnCompletion(
    modifier: Modifier,
    horizontalPadding: Dp,
    singleDownloadComponent: DesktopSingleDownloadComponent,
) {
    Column(modifier) {
        for (configurable in singleDownloadComponent.onCompletion) {
            RenderConfigurable(
                configurable, ConfigurableUiProps(
                    modifier = Modifier
                        // I'm using Configurable object which their renderer by default uses 8.dp, we want 16.dp, so I only add 8.dp here 16-8 == 8
                        // I may improve this later
                        .padding(horizontal = (horizontalPadding - 8.dp).coerceAtLeast(0.dp))
                )
            )
        }
    }
}


@Composable
private fun RenderProgressBar(itemState: IDownloadItemState) {
    val progress = when (itemState) {
        is CompletedDownloadItemState -> 100
        is ProcessingDownloadItemState -> when (val status = itemState.status) {
            is DownloadJobStatus.PreparingFile -> status.percent
            else -> itemState.percent
        }
    }?.let {
        it / 100f
    }

    val status = itemState.statusOrFinished()
    val background = when (status) {
        is DownloadJobStatus.Finished -> myColors.successGradient
        is DownloadJobStatus.Canceled -> if (ExceptionUtils.isNormalCancellation(status.e)) {
            myColors.warningGradient
        } else {
            myColors.errorGradient
        }

        DownloadJobStatus.IDLE -> myColors.warningGradient
        is DownloadJobStatus.Retrying -> myColors.errorGradient
        DownloadJobStatus.Finished -> myColors.successGradient
        is DownloadJobStatus.PreparingFile -> myColors.infoGradient
        DownloadJobStatus.Resuming,
        DownloadJobStatus.Downloading,
            -> myColors.primaryGradient
    }

    Box(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .height(6.dp)
            .background(myColors.onBackground / 0.1f)
    ) {
        progress?.let { progress ->
            Box(
                Modifier
                    .background(background)
                    .fillMaxHeight()
                    .fillMaxWidth(
                        animateFloatAsState(
                            progress,
                            tween(200, easing = LinearEasing)
                        ).value
                    )
            )
        }
        if (progress == null && status is DownloadJobStatus.IsActive) {
            val anim = rememberInfiniteTransition()
            val l = 2000
            val endPos by anim.animateFloat(
                0f,
                1f,
                infiniteRepeatable(tween(l), RepeatMode.Restart)
            )
            val width by anim.animateFloat(
                6f, 16f, infiniteRepeatable(
                    keyframes {
                        durationMillis = l
                        0f atFraction 0f
                        0.75f atFraction 0.25f
                        0f atFraction 1f
                    },
                    repeatMode = RepeatMode.Restart
                )
            )
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(endPos)
            ) {
                Box(
                    Modifier
                        .background(background)
                        .fillMaxHeight()
                        .align(Alignment.CenterEnd)
                        .fillMaxWidth(width)
                )
            }
        }
    }
}

@Composable
private fun RenderPartInfo(
    modifier: Modifier,
    itemState: ProcessingDownloadItemState,
    horizontalPadding: Dp,
) {
    Column(modifier) {
        Column(
            Modifier.weight(1f)
        ) {
            RenderParts(
                itemState.parts,
                Modifier
                    .padding(horizontal = horizontalPadding)
                    .height(4.dp)
                    .clip(myShapes.defaultRounded)
                    .background(myColors.onBackground / 15)
            )
            Box(
                Modifier.weight(1f)
            ) {
                val (onlyActiveParts, setOnlyActiveParts) = rememberSaveable {
                    mutableStateOf(true)
                }
                val listToShow = remember(itemState, onlyActiveParts) {
                    itemState.parts
                        .let { parts ->
                            if (onlyActiveParts) {
                                parts.filter {
                                    when (it.status) {
                                        is PartDownloadStatus.Canceled -> true
                                        PartDownloadStatus.Completed -> false
                                        PartDownloadStatus.IDLE -> false
                                        PartDownloadStatus.ReceivingData -> true
                                        PartDownloadStatus.Connecting -> true
                                    }
                                }
                            } else {
                                parts
                            }
                        }
                        .withIndex()
                        .toList()
                }
                Table(
                    list = listToShow,
                    key = {
                        it.value.id
                    },
                    modifier = Modifier
                        .fillMaxSize(),
                    wrapHeader = {
                        WithContentAlpha(0.75f) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = horizontalPadding)
                                    .padding(vertical = 4.dp)
                            ) {
                                it()
                            }
                        }
                    },
                    tableState = remember {
                        TableState(
                            cells = PartInfoCells.all()
                        )
                    },
                    wrapItem = { _, _, content ->
                        WithContentAlpha(1f) {
                            val interactionSource = remember { MutableInteractionSource() }
                            val isHovered by interactionSource.collectIsHoveredAsState()
                            Box(
                                Modifier
                                    .padding(horizontal = horizontalPadding)
                                    .hoverable(interactionSource)
                                    .background(
                                        if (isHovered) myColors.onSurface / 10
                                        else Color.Transparent
                                    )
                            ) {
                                content()
                            }
                        }
                    }
                ) { cell, it ->
                    when (cell) {
                        PartInfoCells.Number -> {
                            SimpleCellText("${it.index + 1}")
                        }

                        PartInfoCells.Status -> {
                            SimpleCellText(prettifyStatus(it.value.status).rememberString())
                        }

                        PartInfoCells.Downloaded -> {
                            SimpleCellText(
                                convertPositiveSizeToHumanReadable(
                                    it.value.howMuchProceed,
                                    LocalSizeUnit.current
                                ).rememberString()
                            )
                        }

                        PartInfoCells.Total -> {
                            SimpleCellText(
                                it.value.length?.let { length ->
                                    convertPositiveSizeToHumanReadable(length, LocalSizeUnit.current).rememberString()
                                } ?: myStringResource(Res.string.unknown),
                            )
                        }
                    }
                }
                if (useIsInDebugMode()) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = 8.dp, end = 8.dp)
                            .onClick { setOnlyActiveParts(!onlyActiveParts) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Only Actives")
                        Spacer(Modifier.width(4.dp))
                        CheckBox(onlyActiveParts, { setOnlyActiveParts(it) })
                    }
                }
            }
        }
    }
}

private fun prettifyStatus(status: PartDownloadStatus): StringSource {
    return when (status) {
        is PartDownloadStatus.Canceled -> Res.string.disconnected
        PartDownloadStatus.IDLE -> Res.string.idle
        PartDownloadStatus.Completed -> Res.string.finished
        PartDownloadStatus.ReceivingData -> Res.string.downloading
        PartDownloadStatus.Connecting -> Res.string.connecting
    }.asStringSource()
}

@Composable
private fun SimpleCellText(text: String) {
    Text(text, fontSize = myTextSizes.base, maxLines = 1)
}

sealed class PartInfoCells : TableCell<IndexedValue<UiPart>> {
    data object Number : PartInfoCells() {
        override val id: String = "#"
        override val name: StringSource = "#".asStringSource()
        override val size: CellSize = CellSize.Fixed(32.dp)
    }

    data object Status : PartInfoCells() {
        override val id: String = "Status"
        override val name: StringSource = Res.string.status.asStringSource()
        override val size: CellSize = CellSize.Resizeable(100.dp..200.dp)
    }

    data object Downloaded : PartInfoCells() {
        override val id: String = "Downloaded"
        override val name: StringSource = Res.string.parts_info_downloaded_size.asStringSource()
        override val size: CellSize = CellSize.Resizeable(90.dp..200.dp)
    }

    data object Total : PartInfoCells() {
        override val id: String = "Total"
        override val name: StringSource = Res.string.parts_info_total_size.asStringSource()
        override val size: CellSize = CellSize.Resizeable(90.dp..200.dp)
    }

    companion object {
        fun all(): List<PartInfoCells> {
            return listOf(
                Number,
                Status,
                Downloaded,
                Total,
            )
        }
    }
}


@Composable
private fun RenderPropertyItem(propertyItem: SingleDownloadPagePropertyItem) {
    val title = propertyItem.name
    val value = propertyItem.value
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        WithContentAlpha(0.75f) {
            Text(
                text = "${title.rememberString()}:",
                modifier = Modifier.weight(0.3f),
                maxLines = 1,
                fontSize = myTextSizes.base
            )
        }
        WithContentAlpha(1f) {
            Text(
                text = value.rememberString(),
                modifier = Modifier
                    .basicMarquee(
                        iterations = Int.MAX_VALUE
                    )
                    .weight(0.7f),
                maxLines = 1,
                fontSize = myTextSizes.base,
                color = when (propertyItem.valueState) {
                    SingleDownloadPagePropertyItem.ValueType.Normal -> LocalContentColor.current
                    SingleDownloadPagePropertyItem.ValueType.Error -> myColors.error
                    SingleDownloadPagePropertyItem.ValueType.Success -> myColors.success
                }
            )
        }
    }
}

@Composable
private fun RenderInfo(
    modifier: Modifier,
    horizontalPadding: Dp,
    singleDownloadComponent: DesktopSingleDownloadComponent,
) {
    Column(
        modifier
            .padding(horizontal = horizontalPadding)
            .padding(top = 8.dp)
    ) {
        for (propertyItem in singleDownloadComponent.extraDownloadProgressInfo.collectAsState().value) {
            Spacer(Modifier.height(2.dp))
            RenderPropertyItem(propertyItem)
        }
    }
}

@Composable
private fun RenderActions(
    itemState: ProcessingDownloadItemState,
    component: DesktopSingleDownloadComponent,
    showDetails: Boolean,
    errorReason: DownloadErrorReason?,
) {
    val isActive = itemState.status is DownloadJobStatus.IsActive
    val startsOverAfterPause = itemState.supportResume != true
    val deletesOnCancel by component.deletePartialFileOnDownloadCancellation.collectAsState()
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WithConfirmation(
            message = myStringResource(Res.string.unsupported_resume_warning),
            confirmText = myStringResource(Res.string.stop_anyway),
            isNeeded = isActive && startsOverAfterPause,
            onConfirm = component::pause,
        ) { ask ->
            val canBeResumed = itemState.canBeResumed()
            PrimaryMainIconButton(
                icon = if (canBeResumed) MyIcons.resume else MyIcons.pause,
                contentDescription = (if (canBeResumed) Res.string.resume else Res.string.pause).asStringSource(),
                enabled = canBeResumed || itemState.canBePaused(),
                onClick = { if (isActive) ask(component::toggle) else component.toggle() },
            )
        }
        IconActionButton(
            icon = MyIcons.refresh,
            contentDescription = (if (isActive) "Reconnect" else "Retry").asStringSource(),
            enabled = if (isActive) !startsOverAfterPause else itemState.canBeResumed(),
            onClick = component::reconnect,
        )
        IconActionButton(
            icon = MyIcons.stop,
            contentDescription = (
                    if (deletesOnCancel) "Cancel and delete the partial file"
                    else "Cancel, keep the partial file"
                    ).asStringSource(),
            onClick = component::cancel,
        )
        WithConfirmation(
            message = "Delete this download and its partial file?",
            confirmText = myStringResource(Res.string.delete),
            isNeeded = true,
            onConfirm = component::delete,
        ) { ask ->
            IconActionButton(
                icon = MyIcons.remove,
                contentDescription = "Delete Download".asStringSource(),
                onClick = { ask {} },
            )
        }
        Spacer(Modifier.weight(1f))
        errorReason?.let {
            TransparentIconActionButton(
                icon = MyIcons.question,
                contentDescription = it.title.asStringSource(),
                contentColor = myColors.error,
                onClick = component::openDownloadErrorPage,
            )
        }
        DownloadFirstButton(itemState.id)
        TransparentIconActionButton(
            icon = if (showDetails) MyIcons.up else MyIcons.down,
            contentDescription = (if (showDetails) "Hide Details" else "Show Details").asStringSource(),
            onClick = { component.setShowPartInfo(!showDetails) },
        )
    }
}

/** [content] gets a function that asks before [onConfirm] when it [isNeeded], and runs its parameter otherwise */
@Composable
private fun WithConfirmation(
    message: String,
    confirmText: String,
    isNeeded: Boolean,
    onConfirm: () -> Unit,
    content: @Composable (ask: (orElse: () -> Unit) -> Unit) -> Unit,
) {
    var isAsking by remember(isNeeded) { mutableStateOf(false) }
    Box {
        content { orElse -> if (isNeeded) isAsking = true else orElse() }
        if (isAsking) {
            MyDropDown(
                onDismissRequest = { isAsking = false },
                offset = DpOffset(0.dp, 4.dp),
                anchor = Alignment.BottomStart,
                alignment = Alignment.BottomEnd,
            ) {
                val shape = myShapes.defaultRounded
                Row(
                    Modifier
                        .fadeInOnShow()
                        .shadow(8.dp, shape)
                        .clip(shape)
                        .background(myColors.surface)
                        .border(1.dp, myColors.menuBorderColor, shape)
                        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(message, Modifier.widthIn(max = 230.dp), fontSize = myTextSizes.sm)
                    UiButton(
                        confirmText,
                        onClick = {
                            isAsking = false
                            onConfirm()
                        },
                        variant = ButtonVariant.Destructive,
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderParts(parts: List<UiPart>, modifier: Modifier) {
    Row(
        modifier
            .fillMaxWidth()
    ) {
        if (parts.isNotEmpty()) {
            val sortedParts = remember(parts) {
                parts.sortedBy {
                    it.id
                }
            }
            for (p in sortedParts) {
                val partSpace = p.partSpace
                if (partSpace <= 0f) continue
                key(p.id) {
                    RenderPart(
                        p,
                        Modifier
                            .fillMaxHeight()
                            .weight(partSpace)
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderPart(part: UiPart, modifier: Modifier) {
    val partProgress = part.percent?.let {
        it / 100f
    } ?: 0f

    val foregroundColor = when (part.status) {
        is PartDownloadStatus.Canceled -> myColors.error
        PartDownloadStatus.Completed -> myColors.info
        PartDownloadStatus.IDLE -> myColors.info / 25
        PartDownloadStatus.ReceivingData -> myColors.success
        PartDownloadStatus.Connecting -> myColors.warning
    }
    Row(modifier) {
        Box(
            Modifier
                .fillMaxSize()
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(partProgress)
                    .fillMaxHeight()
                    .background(foregroundColor)
            )
        }
    }
}
