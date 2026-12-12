package com.abdownloadmanager.desktop.pages.home

import com.abdownloadmanager.shared.pagemanager.EditDownloadDialogManager
import com.abdownloadmanager.shared.pagemanager.FileChecksumDialogManager
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pagemanager.DownloadDialogManager
import com.abdownloadmanager.shared.pages.home.AbstractDownloadActions
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.util.compose.action.MenuItem
import ir.amirab.util.compose.action.buildMenu
import ir.amirab.util.compose.action.simpleAction
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.osfileutil.FileUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ir.amirab.downloader.monitor.isFinished
import ir.amirab.util.flow.mapStateFlow

class DesktopDownloadActions(
    scope: CoroutineScope,
    downloadSystem: DownloadSystem,
    downloadDialogManager: DownloadDialogManager,
    editDownloadDialogManager: EditDownloadDialogManager,
    fileChecksumDialogManager: FileChecksumDialogManager,
    selections: StateFlow<List<IDownloadItemState>>,
    queueManager: QueueManager,
    categoryManager: CategoryManager,
    openFile: (Long) -> Unit,
    openWith: (Long) -> Unit,
    requestDelete: (List<Long>) -> Unit,
    mainItem: StateFlow<Long?>,
    requestShowQRCode: (List<Long>) -> Unit,
    private val openFolder: (Long) -> Unit,
) : AbstractDownloadActions(
    scope = scope,
    downloadSystem = downloadSystem,
    downloadDialogManager = downloadDialogManager,
    editDownloadDialogManager = editDownloadDialogManager,
    fileChecksumDialogManager = fileChecksumDialogManager,
    selections = selections,
    queueManager = queueManager,
    categoryManager = categoryManager,
    openFile = openFile,
    openWith = openWith,
    requestDelete = requestDelete,
    mainItem = mainItem,
    requestShowQR = requestShowQRCode,
) {
    val openFolderAction = simpleAction(
        title = Res.string.open_folder.asStringSource(),
        icon = MyIcons.folderOpen,
        onActionPerformed = {
            scope.launch {
                val d = defaultItem.value ?: return@launch
                openFolder(d.id)
            }
        }
    )

    // MyIDM: check finished downloads against their expected checksum again
    val verifyChecksumAction = simpleAction(
        title = Res.string.verify_checksum.asStringSource(),
        icon = MyIcons.check,
        checkEnable = selections.mapStateFlow { list -> list.any { it.isFinished() } },
        onActionPerformed = {
            scope.launch {
                val verifier = org.koin.mp.KoinPlatform.getKoin()
                    .get<com.abdownloadmanager.shared.util.checksum.ChecksumVerifier>()
                selections.value
                    .filter { it.isFinished() }
                    .forEach { state ->
                        downloadSystem.getDownloadItemById(state.id)?.let { verifier.verify(it) }
                    }
            }
        }
    )

    // MyIDM: take the next download caught in the browser as the new link of this item
    val refreshLinkAction = simpleAction(
        title = Res.string.refresh_link.asStringSource(),
        icon = MyIcons.refresh,
        checkEnable = selections.mapStateFlow { list -> list.size == 1 && !list.first().isFinished() },
        onActionPerformed = {
            scope.launch {
                val item = selections.value.singleOrNull() ?: return@launch
                org.koin.mp.KoinPlatform.getKoin()
                    .get<com.abdownloadmanager.desktop.linkrefresh.LinkRefreshManager>()
                    .startRefresh(item.id)
            }
        }
    )

    val menu: List<MenuItem> = buildMenu {
        +openFileAction
        if (FileUtils.isOpenFileWithSupported) {
            +openWithAction
        }
        +openFolderAction
        +resumeAction
        +pauseAction
        // MyIDM (D-044)
        +com.abdownloadmanager.desktop.priority.PriorityActions.downloadFirst(selections)
        +com.abdownloadmanager.desktop.priority.PriorityActions.menu(selections)
        separator()
        +deleteAction
        +reDownloadAction
        separator()
        +moveToQueueItems
        +moveToCategoryAction
        separator()
        subMenu(Res.string.copy.asStringSource(), MyIcons.copy) {
            +copyDownloadLinkAction
            +copyDownloadCredentialsAsJsonAction
            +copyDownloadCredentialsAsCurlAction
            +copyDownloadCredentialsAsQRAction
        }
        +editDownloadAction
        +refreshLinkAction
        +fileChecksumAction
        +verifyChecksumAction
        +openDownloadDialogAction
    }
}
