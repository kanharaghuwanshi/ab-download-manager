package com.abdownloadmanager.shared.downloaderinui.ytdlp

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkCheckerFactory
import com.abdownloadmanager.shared.downloaderinui.edit.CanEditDownloadResult
import com.abdownloadmanager.shared.downloaderinui.edit.DownloadConflictDetector
import com.abdownloadmanager.shared.downloaderinui.edit.EditDownloadChecker
import com.abdownloadmanager.shared.downloaderinui.edit.EditDownloadCheckerFactory
import com.abdownloadmanager.shared.downloaderinui.edit.EditDownloadInputs
import com.abdownloadmanager.shared.ui.configurable.item.FileChecksumConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ToggleableSpeedLimitConfigurable
import com.abdownloadmanager.shared.util.EmptyStringSource
import com.abdownloadmanager.shared.util.FileChecksum
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import ir.amirab.downloader.downloaditem.DownloadJobExtraConfig
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloadItem
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpInfo
import ir.amirab.util.FileNameValidator
import ir.amirab.util.HttpUrlUtils
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

class YtDlpEditDownloadChecker(
    currentDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
    editedDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
    linkChecker: YtDlpLinkChecker,
    conflictDetector: DownloadConflictDetector,
    scope: CoroutineScope,
) : EditDownloadChecker<YtDlpDownloadItem, YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes, YtDlpLinkChecker>(
    currentDownloadItem = currentDownloadItem,
    editedDownloadItem = editedDownloadItem,
    linkChecker = linkChecker,
    conflictDetector = conflictDetector,
    scope = scope,
) {
    init {
        editedDownloadItem.onEach { _canEditResult.value = CanEditDownloadResult.Waiting }.launchIn(scope)
    }

    override fun check() {
        val current = currentDownloadItem.value
        val edited = editedDownloadItem.value
        _canEditResult.value = when {
            current == edited -> CanEditDownloadResult.NothingChanged
            !HttpUrlUtils.isValidUrl(edited.link) -> CanEditDownloadResult.InvalidURL
            edited.name != current.name && !FileNameValidator.isValidFileName(edited.name) -> CanEditDownloadResult.InvalidFileName
            edited.name != current.name && conflictDetector.checkAlreadyExists(current, edited) ->
                CanEditDownloadResult.FileNameAlreadyExists

            // the sizes are only estimates, there is nothing to compare
            else -> CanEditDownloadResult.CanEdit(emptyList())
        }
    }
}

class YtDlpEditDownloadInputs(
    currentDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
    editedDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
    mapper: YtDlpMapper,
    conflictDetector: DownloadConflictDetector,
    linkCheckerFactory: LinkCheckerFactory<YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes, YtDlpLinkChecker>,
    editDownloadCheckerFactory: EditDownloadCheckerFactory<YtDlpDownloadItem, YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes, YtDlpLinkChecker>,
    scope: CoroutineScope,
    private val sizeAndSpeedUnitProvider: SizeAndSpeedUnitProvider,
) : EditDownloadInputs<YtDlpDownloadItem, YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes, YtDlpLinkChecker, YtDlpMapper>(
    currentDownloadItem,
    editedDownloadItem,
    mapper = mapper,
    scope = scope,
    conflictDetector = conflictDetector,
    linkCheckerFactory = linkCheckerFactory,
    editDownloadCheckerFactory = editDownloadCheckerFactory,
) {
    override val configurableList = listOf(
        YtDlpFormatConfigurable(responseInfo, credentials, scope).configurable,
        ToggleableSpeedLimitConfigurable(
            Res.string.download_item_settings_speed_limit.asStringSource(),
            Res.string.download_item_settings_speed_limit_description.asStringSource(),
            backedBy = editedDownloadItem.mapTwoWayStateFlow(
                map = { it.speedLimit },
                unMap = { copy(speedLimit = it) },
            ),
            describe = {
                if (it == 0L) Res.string.unlimited.asStringSource()
                else convertPositiveSpeedToHumanReadable(it, sizeAndSpeedUnitProvider.speedUnit.value).asStringSource()
            }
        ),
        FileChecksumConfigurable(
            Res.string.download_item_settings_file_checksum.asStringSource(),
            Res.string.download_item_settings_file_checksum_description.asStringSource(),
            backedBy = editedDownloadItem.mapTwoWayStateFlow(
                map = { item -> item.fileChecksum?.let { runCatching { FileChecksum.fromString(it) }.getOrNull() } },
                unMap = { copy(fileChecksum = it?.toString()) },
            ),
            describe = { EmptyStringSource }
        ),
        StringConfigurable(
            Res.string.download_item_settings_download_page.asStringSource(),
            Res.string.download_item_settings_download_page_description.asStringSource(),
            backedBy = credentials.mapTwoWayStateFlow(
                map = { it.downloadPage.orEmpty() },
                unMap = { copy(downloadPage = it.takeIf { it.isNotEmpty() }) },
            ),
            describe = { EmptyStringSource }
        ),
    )
    override val downloadJobConfig: StateFlow<DownloadJobExtraConfig?> = MutableStateFlow(null)

    override fun applyEditedItemTo(item: YtDlpDownloadItem) {
        val edited = editedDownloadItem.value
        item.withCredentials(edited)
        item.folder = edited.folder
        item.name = edited.name
        item.speedLimit = edited.speedLimit
        item.fileChecksum = edited.fileChecksum
    }

    override fun downloadSizeToStringSource(downloadSize: DownloadSize.Bytes): StringSource =
        downloadSize.asStringSource(sizeAndSpeedUnitProvider.sizeUnit.value)
}
