package com.abdownloadmanager.desktop.pages.addDownload.single

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.abdownloadmanager.shared.ui.widget.compact.*
import com.abdownloadmanager.desktop.ui.template.DialogFooter
import ir.amirab.downloader.queue.DefaultQueueInfo
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberDialogState
import arrow.core.Some
import com.abdownloadmanager.desktop.pages.addDownload.shared.*
import com.abdownloadmanager.desktop.window.custom.BaseOptionDialog
import com.abdownloadmanager.desktop.window.moveSafe
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.downloaderinui.add.CanAddResult
import com.abdownloadmanager.shared.pages.adddownload.shared.LastUsedLocationsProp
import com.abdownloadmanager.shared.pages.adddownload.shared.RememberFolderProp
import com.abdownloadmanager.shared.pages.adddownload.single.BaseAddSingleDownloadComponent
import com.abdownloadmanager.shared.ui.widget.*
import com.abdownloadmanager.shared.util.ClipboardUtil
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.mvi.HandleEffects
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.WithContentColor
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.utils.OnDuplicateStrategy
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource
import java.awt.MouseInfo

@Composable
fun AddDownloadPage(
    component: BaseAddSingleDownloadComponent,
) {
    val onDuplicateStrategy by component.onDuplicateStrategy.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        val credentials by component.credentials.collectAsState()
        fun setLink(link: String) {
            component.setCredentials(
                credentials.copy(link = Some(link))
            )
        }

        HandleEffects(component) {
            when (it) {
                is BaseAddSingleDownloadComponent.Effects.Common -> {
                    when (it) {
                        is BaseAddSingleDownloadComponent.Effects.Common.SuggestUrl -> {
                            setLink(it.link)
                        }
                    }
                }

                is BaseAddSingleDownloadComponent.Effects.Platform -> {
                    // support platform effects if any
                }
            }
        }
        Row(verticalAlignment = Alignment.Top) {
            UrlTextField(
                text = credentials.link,
                setText = {
                    setLink(it)
                },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            IconActionButton(MyIcons.refresh, Res.string.refresh.asStringSource()) {
                component.refresh()
            }
        }
        FileSummary(component)
        val canAddResult by component.canAddResult.collectAsState()
        val name by component.name.collectAsState()
        FormRow({ FormLabel(myStringResource(Res.string.name)) }) {
            NameTextField(
                text = name,
                setText = {
                    component.setName(it)
                },
                errorText = when (canAddResult) {
                    is CanAddResult.DownloadAlreadyExists -> {
                        if (onDuplicateStrategy == null) {
                            myStringResource(Res.string.download_already_exists)
                        } else {
                            null
                        }
                    }

                    CanAddResult.InvalidFileName -> myStringResource(Res.string.invalid_file_name)
                    else -> null
                }.takeIf { name.isNotEmpty() }
            )
        }
        val isFolderChanged by component.isFolderChangedResult.collectAsState()
        val rememberFolderAsDefault by component.rememberFolderAsDefault.collectAsState()
        FormRow({ FormLabel(myStringResource(Res.string.save_to)) }) {
            LocationTextField(
                modifier = Modifier.fillMaxWidth(),
                text = component.folder.collectAsState().value,
                setText = {
                    component.setFolder(it)
                },
                errorText = when (canAddResult) {
                    CanAddResult.CantWriteInThisFolder -> myStringResource(Res.string.cant_write_to_this_folder)
                    else -> null
                },
                lastUsedLocations = LastUsedLocationsProp(
                    locations = component.lastUsedLocations.collectAsState().value,
                    onRequestRemove = component::removeFromLastDownloadLocation,
                ),
                rememberFolderAsDefault = RememberFolderProp(
                    isEnabled = isFolderChanged.isChanged,
                    value = rememberFolderAsDefault,
                    onValueChange = component::setRememberFolderAsDefault,
                    categoryName = isFolderChanged.categoryOrNull()?.name,
                ),
            )
        }
        val useCategory by component.useCategory.collectAsState()
        FormRow({
            LabeledCheckbox(
                value = useCategory,
                onValueChange = component::setUseCategory,
                description = myStringResource(Res.string.use_category),
            )
        }) {
            Row(
                modifier = Modifier.height(IntrinsicSize.Max),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CategorySelect(
                    modifier = Modifier.weight(1f),
                    enabled = useCategory,
                    categories = component.categories.collectAsState().value,
                    selectedCategory = component.selectedCategory.collectAsState().value,
                    onCategorySelected = {
                        component.setSelectedCategory(it)
                    },
                )
                Spacer(Modifier.width(6.dp))
                CategoryAddButton(
                    enabled = useCategory,
                    modifier = Modifier.fillMaxHeight(),
                    onClick = {
                        component.addNewCategory()
                    },
                )
            }
        }
        // MyIDM: from a download button on a page item (D-040)
        if (component is DesktopAddSingleDownloadComponent && component.fromPageButton) {
            PageButtonDialogChoice(component)
        }
        }
        DialogFooter { MainActionButtons(component) }
        if (component.showSolutionsOnDuplicateDownloadUi) {
            ShowSolutionsOnDuplicateDownload(component)
        }
        ShowAddToQueueDialog(
            queueComponent = component.selectQueueComponent,
        )
        if (component.showMoreSettings) {
            ExtraConfig(
                onDismiss = { component.showMoreSettings = false },
                configurables = component.configurables,
            )
        }
    }
}

@Composable
private fun ShowSolutionsOnDuplicateDownload(component: BaseAddSingleDownloadComponent) {
    val state = rememberDialogState(
        initialBoundsProvider = WindowBoundsProvider(
            sizeProvider = WindowSizeProvider.Unconstrained
        )
    )
    val close = {
        component.showSolutionsOnDuplicateDownloadUi = false
    }
    val onDuplicateStrategy by component.onDuplicateStrategy.collectAsState()
    BaseOptionDialog(
        onCloseRequest = close,
        state = state,
        resizeable = false,
    ) {
        LaunchedEffect(window) {
            window.moveSafe(
                MouseInfo.getPointerInfo().location.run {
                    DpOffset(
                        x = x.dp,
                        y = y.dp
                    )
                }
            )
        }


        val shape = myShapes.defaultRounded
        Column(
            Modifier
                .clip(shape)
                .border(1.dp, myColors.onBackground / 0.1f, shape)
                .background(myColors.surface)
        ) {
            WithContentColor(myColors.onBackground) {
                Column(
                    Modifier.widthIn(max = 300.dp)
                ) {
                    WindowDraggableArea(Modifier) {
                        Column(
                            Modifier.padding(vertical = 8.dp, horizontal = 16.dp)
                        ) {
                            Text(
                                myStringResource(Res.string.select_a_solution),
                                Modifier,
                                fontSize = myTextSizes.base
                            )
                            Spacer(Modifier.height(8.dp))
                            WithContentAlpha(0.75f) {
                                Text(
                                    myStringResource(Res.string.select_download_strategy_description),
                                    Modifier,
                                    fontSize = myTextSizes.sm,
                                )
                            }
                        }
                    }
                    Column(
                        Modifier
                            .padding(horizontal = 8.dp)
                            .padding(bottom = 8.dp)
                    ) {
                        Spacer(Modifier.height(4.dp))
                        Divider()
                        Spacer(Modifier.height(4.dp))
                        Column {
                            OnDuplicateStrategySolutionItem(
                                isSelected = onDuplicateStrategy == OnDuplicateStrategy.AddNumbered,
                                title = myStringResource(Res.string.download_strategy_add_a_numbered_file),
                                description = myStringResource(Res.string.download_strategy_add_a_numbered_file_description),
                            ) {
                                component.setOnDuplicateStrategy(OnDuplicateStrategy.AddNumbered)
                                close()
                            }
                            OnDuplicateStrategySolutionItem(
                                isSelected = onDuplicateStrategy == OnDuplicateStrategy.OverrideDownload,
                                title = myStringResource(Res.string.download_strategy_override_existing_file),
                                description = myStringResource(Res.string.download_strategy_override_existing_file_description),
                            ) {
                                component.setOnDuplicateStrategy(OnDuplicateStrategy.OverrideDownload)
                                close()
                            }
                            OnDuplicateStrategySolutionItem(
                                isSelected = null,
                                title = myStringResource(Res.string.download_strategy_update_download_link),
                                description = myStringResource(Res.string.download_strategy_update_download_link_description),
                            ) {
                                component.updateDownloadCredentialsOfOriginalDownload()
                                close()
                            }
                            OnDuplicateStrategySolutionItem(
                                isSelected = null,
                                title = myStringResource(Res.string.download_strategy_show_downloaded_file),
                                description = myStringResource(Res.string.download_strategy_show_downloaded_file_description),
                            ) {
                                component.openDownloadFileForCurrentLink()
                                close()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnDuplicateStrategySolutionItem(
    title: String,
    description: String,
    isSelected: Boolean?,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        isSelected?.let {
            CheckBox(isSelected, { onClick() }, size = 12.dp)
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                title,
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            WithContentAlpha(0.7f) {
                Text(
                    text = description,
                    fontSize = myTextSizes.sm,
                    modifier = Modifier
                )
            }
        }

    }
}


@Composable
private fun Divider() {
    Spacer(
        Modifier.fillMaxWidth()
            .height(1.dp)
            .background(myColors.onBackground / 10),
    )
}


@Composable
private fun FormLabel(text: String) {
    WithContentAlpha(0.75f) { Text(text, maxLines = 1) }
}

/** labels in a column of their own, so that all fields start at the same place */
@Composable
private fun FormRow(label: @Composable () -> Unit, field: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.width(118.dp).heightIn(min = 30.dp), contentAlignment = Alignment.CenterStart) { label() }
        Box(Modifier.weight(1f)) { field() }
    }
}

/** MyIDM (D-045): type, size, "can be resumed" and errors of the link in one line of a fixed height */
@Composable
private fun FileSummary(component: BaseAddSingleDownloadComponent) {
    val isLinkLoading by component.isLinkLoading.collectAsState()
    val responseResult by component.checkResponseResult.collectAsState()
    val downloadItem by component.downloadItem.collectAsState()
    val response = responseResult?.getOrNull()
    val error by component.lastError.collectAsState()
    Row(
        Modifier.fillMaxWidth().height(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val iconModifier = Modifier.size(mySpacings.iconSize)
        val reason = error
        when {
            isLinkLoading -> {
                LoadingIndicator(iconModifier, strokeWidth = 2.dp)
                FormLabel("Checking the link…")
            }

            reason != null -> {
                MyIcon(
                    if (response?.requireBasicAuth == true) MyIcons.lock else MyIcons.info,
                    null, iconModifier, tint = myColors.error,
                )
                Text(
                    reason.title,
                    Modifier.weight(1f, false).clickable(onClick = component::openDownloadErrorDialog),
                    color = myColors.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            responseResult != null -> {
                MyIcon(component.iconProvider.rememberIcon(downloadItem.name), null, iconModifier)
                Text(component.getLengthString().rememberString(), fontWeight = FontWeight.Medium, maxLines = 1)
                if (response?.isSuccessFul == true) {
                    if (response.resumeSupport) UiBadge("Can be resumed", color = myColors.success)
                    else UiBadge("Can't be resumed", color = myColors.warning)
                }
            }

            else -> FormLabel("Enter a download link")
        }
    }
}

/** MyIDM: lets the user skip this window for the next page-button downloads (D-040) */
@Composable
private fun PageButtonDialogChoice(component: DesktopAddSingleDownloadComponent) {
    val showAddDialog by component.pageButtonShowAddDialog.collectAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .onClick { component.pageButtonShowAddDialog.value = !showAddDialog }
    ) {
        CheckBox(
            size = 16.dp,
            value = !showAddDialog,
            onValueChange = { component.pageButtonShowAddDialog.value = !it }
        )
        Spacer(Modifier.width(8.dp))
        Text("Don't show this window for page download buttons (start at once)")
    }
}

@Composable
private fun MainActionButtons(component: BaseAddSingleDownloadComponent) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val responseResult by component.checkResponseResult.collectAsState()
        TransparentIconActionButton(
            MyIcons.settings,
            Res.string.settings.asStringSource(),
            indicateActive = component.showMoreSettings,
            requiresAttention = responseResult?.getOrNull()?.requireBasicAuth ?: false
        ) {
            component.showMoreSettings = true
        }
        Spacer(Modifier.weight(1f))
        UiButton(
            text = myStringResource(Res.string.cancel),
            variant = ButtonVariant.Ghost,
            onClick = {
                component.onRequestClose()
            },
        )
        val onDuplicateStrategy by component.onDuplicateStrategy.collectAsState()
        val canAddResult by component.canAddResult.collectAsState()
        if (canAddResult is CanAddResult.DownloadAlreadyExists && onDuplicateStrategy == null) {
            if (component.shouldShowOpenFile.collectAsState().value) {
                ActionButton(
                    text = myStringResource(Res.string.open_file),
                    modifier = Modifier,
                    onClick = { component.openExistingFile() },
                    onLongClick = { component.openExistingFile(useAppChooser = true) },
                )
            }
            PrimaryMainActionButton(
                text = myStringResource(Res.string.show_solutions),
                modifier = Modifier,
                onClick = { component.showSolutionsOnDuplicateDownloadUi = true },
            )
        } else {
            val canAddToDownloads by component.canAddToDownloads.collectAsState()
            if (onDuplicateStrategy != null) {
                ActionButton(
                    text = myStringResource(Res.string.change_solution),
                    modifier = Modifier,
                    onClick = { component.showSolutionsOnDuplicateDownloadUi = true },
                )
            }
            // MyIDM: into the Main queue, not started
            ActionButton(
                text = myStringResource(Res.string.download_later),
                modifier = Modifier,
                enabled = canAddToDownloads,
                onClick = {
                    component.onRequestAddToQueue(DefaultQueueInfo.ID, startQueue = false)
                },
            )
            ActionButton(
                text = myStringResource(Res.string.add),
                modifier = Modifier,
                enabled = canAddToDownloads,
                onClick = {
                    component.selectQueueComponent.openAddToQueueDialog()
                },
                onLongClick = {
                    component.selectQueueComponent.fastConfirm()
                }
            )
            PrimaryMainActionButton(
                text = myStringResource(Res.string.download),
                modifier = Modifier,
                enabled = canAddToDownloads,
                onClick = {
                    component.onRequestDownload()
                },
            )
        }
    }
}

fun getExtension(s: String): String? {
    if (s.isBlank()) return null
    return s.substringAfterLast(".", "")
        .takeIf { it.isNotBlank() }
}


@Composable
private fun UrlTextField(
    text: String,
    setText: (String) -> Unit,
    errorText: String? = null,
    modifier: Modifier = Modifier,
) {
    MyTextFieldWithIcons(
        text,
        setText,
        myStringResource(Res.string.download_link),
        modifier = modifier.fillMaxWidth(),
        end = {
            MyTextFieldIcon(MyIcons.paste) {
                setText(
                    ClipboardUtil.read()
                        .orEmpty()
                )
            }
        },
        errorText = errorText
    )
}

@Composable
private fun NameTextField(
    text: String,
    setText: (String) -> Unit,
    errorText: String? = null,
) {
    MyTextFieldWithIcons(
        text,
        setText,
        myStringResource(Res.string.name),
        modifier = Modifier.fillMaxWidth(),
        errorText = errorText,
    )
}

