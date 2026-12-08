package com.abdownloadmanager.shared.downloaderinui.torrent

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.downloaderinui.CredentialAndItemMapper
import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkCheckerFactory
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadInputs
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadUiChecker
import com.abdownloadmanager.shared.downloaderinui.edit.CanEditDownloadResult
import com.abdownloadmanager.shared.downloaderinui.edit.DownloadConflictDetector
import com.abdownloadmanager.shared.downloaderinui.edit.EditDownloadChecker
import com.abdownloadmanager.shared.downloaderinui.edit.EditDownloadCheckerFactory
import com.abdownloadmanager.shared.downloaderinui.edit.EditDownloadInputs
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ToggleableSpeedLimitConfigurable
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.EmptyStringSource
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import com.abdownloadmanager.shared.util.convertPositiveSizeToHumanReadable
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import ir.amirab.downloader.downloaditem.DownloadJobExtraConfig
import ir.amirab.downloader.downloaditem.torrent.TorrentCredentials
import ir.amirab.downloader.downloaditem.torrent.TorrentDownloadItem
import ir.amirab.downloader.downloaditem.torrent.TorrentLinks
import ir.amirab.downloader.downloaditem.torrent.TorrentMetainfo
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

class TorrentMapper : CredentialAndItemMapper<TorrentCredentials, TorrentDownloadItem> {
    override fun itemToCredentials(item: TorrentDownloadItem) =
        TorrentCredentials(item.link, item.downloadPage, item.selectedFiles)

    override fun appliedCredentialsToItem(item: TorrentDownloadItem, credentials: TorrentCredentials) =
        item.copy().withCredentials(credentials)

    override fun itemWithEditedName(item: TorrentDownloadItem, name: String) = item.copy(name = name)
    override fun credentialsWithEditedLink(credentials: TorrentCredentials, link: String) =
        // the files of another torrent are other files
        credentials.copy(link = link, selectedFiles = credentials.selectedFiles.takeIf { link == credentials.link })
}

private fun speedLimitConfigurable(backedBy: MutableStateFlow<Long>, units: SizeAndSpeedUnitProvider) =
    ToggleableSpeedLimitConfigurable(
        Res.string.download_item_settings_speed_limit.asStringSource(),
        Res.string.download_item_settings_speed_limit_description.asStringSource(),
        backedBy = backedBy,
        describe = {
            if (it == 0L) Res.string.unlimited.asStringSource()
            else convertPositiveSpeedToHumanReadable(it, units.speedUnit.value).asStringSource()
        }
    )

private fun downloadPageConfigurable(credentials: MutableStateFlow<TorrentCredentials>) = StringConfigurable(
    Res.string.download_item_settings_download_page.asStringSource(),
    Res.string.download_item_settings_download_page_description.asStringSource(),
    backedBy = credentials.mapTwoWayStateFlow(
        map = { it.downloadPage.orEmpty() },
        unMap = { copy(downloadPage = it.takeIf { it.isNotEmpty() }) },
    ),
    describe = { EmptyStringSource }
)

private fun filesConfigurable(
    credentials: MutableStateFlow<TorrentCredentials>,
    linkChecker: TorrentLinkChecker,
    units: SizeAndSpeedUnitProvider,
) = TorrentFilesConfigurable(
    backedBy = credentials.mapTwoWayStateFlow(
        map = { it.selectedFiles },
        unMap = { copy(selectedFiles = it) },
    ),
    files = linkChecker.files,
    sizeText = { convertPositiveSizeToHumanReadable(it, units.sizeUnit.value).getString() },
)

class TorrentNewDownloadUiChecker(
    initCredentials: TorrentCredentials,
    linkCheckerFactory: LinkCheckerFactory<TorrentCredentials, TorrentInfo, DownloadSize.Bytes, TorrentLinkChecker>,
    initialFolder: String,
    initialName: String,
    downloadSystem: DownloadSystem,
    scope: CoroutineScope,
) : NewDownloadUiChecker<TorrentCredentials, TorrentInfo, DownloadSize.Bytes, TorrentLinkChecker>(
    initialCredentials = initCredentials,
    linkCheckerFactory = linkCheckerFactory,
    initialFolder = initialFolder,
    initialName = initialName,
    downloadSystem = downloadSystem,
    scope = scope,
) {
    val torrentLinkChecker: TorrentLinkChecker get() = linkChecker
}

class TorrentNewDownloadInputs(
    checker: TorrentNewDownloadUiChecker,
    private val units: SizeAndSpeedUnitProvider,
) : NewDownloadInputs<TorrentDownloadItem, TorrentCredentials, TorrentInfo, DownloadSize.Bytes, TorrentLinkChecker>(checker) {
    private val speedLimit = MutableStateFlow(0L)

    override val downloadItem: StateFlow<TorrentDownloadItem> = combineStateFlows(
        credentials, folder, name, speedLimit,
    ) { credentials, folder, name, speedLimit ->
        TorrentDownloadItem(
            id = -1,
            folder = folder,
            name = name,
            link = credentials.link,
            dateAdded = openedTime,
            speedLimit = speedLimit,
        ).withCredentials(credentials)
    }
    override val downloadJobConfig: StateFlow<DownloadJobExtraConfig?> = MutableStateFlow(null)

    override fun applyHostSettingsToExtraConfig(extraConfig: PerHostSettingsItem) {
        extraConfig.speedLimit?.let { speedLimit.value = it }
    }

    override val configurableList: List<Configurable<*>> = listOf(
        filesConfigurable(credentials, checker.torrentLinkChecker, units),
        speedLimitConfigurable(speedLimit, units),
        downloadPageConfigurable(credentials),
    )

    override fun downloadSizeToStringSource(downloadSize: DownloadSize.Bytes): StringSource =
        downloadSize.asStringSource(units.sizeUnit.value)
}

class TorrentEditDownloadChecker(
    currentDownloadItem: MutableStateFlow<TorrentDownloadItem>,
    editedDownloadItem: MutableStateFlow<TorrentDownloadItem>,
    linkChecker: TorrentLinkChecker,
    conflictDetector: DownloadConflictDetector,
    scope: CoroutineScope,
) : EditDownloadChecker<TorrentDownloadItem, TorrentCredentials, TorrentInfo, DownloadSize.Bytes, TorrentLinkChecker>(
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
            runCatching { TorrentLinks.validate(edited.link) }.isFailure -> CanEditDownloadResult.InvalidURL
            edited.name != current.name && !TorrentMetainfo.isSafeSegment(edited.name) -> CanEditDownloadResult.InvalidFileName
            edited.name != current.name && conflictDetector.checkAlreadyExists(current, edited) ->
                CanEditDownloadResult.FileNameAlreadyExists

            else -> CanEditDownloadResult.CanEdit(emptyList())
        }
    }
}

class TorrentEditDownloadInputs(
    currentDownloadItem: MutableStateFlow<TorrentDownloadItem>,
    editedDownloadItem: MutableStateFlow<TorrentDownloadItem>,
    mapper: TorrentMapper,
    conflictDetector: DownloadConflictDetector,
    linkCheckerFactory: LinkCheckerFactory<TorrentCredentials, TorrentInfo, DownloadSize.Bytes, TorrentLinkChecker>,
    editDownloadCheckerFactory: EditDownloadCheckerFactory<TorrentDownloadItem, TorrentCredentials, TorrentInfo, DownloadSize.Bytes, TorrentLinkChecker>,
    scope: CoroutineScope,
    private val units: SizeAndSpeedUnitProvider,
) : EditDownloadInputs<TorrentDownloadItem, TorrentCredentials, TorrentInfo, DownloadSize.Bytes, TorrentLinkChecker, TorrentMapper>(
    currentDownloadItem,
    editedDownloadItem,
    mapper = mapper,
    scope = scope,
    conflictDetector = conflictDetector,
    linkCheckerFactory = linkCheckerFactory,
    editDownloadCheckerFactory = editDownloadCheckerFactory,
) {
    override val configurableList: List<Configurable<*>> = listOf(
        filesConfigurable(credentials, linkChecker, units),
        speedLimitConfigurable(
            editedDownloadItem.mapTwoWayStateFlow(map = { it.speedLimit }, unMap = { copy(speedLimit = it) }),
            units,
        ),
        downloadPageConfigurable(credentials),
    )
    override val downloadJobConfig: StateFlow<DownloadJobExtraConfig?> = MutableStateFlow(null)

    override fun applyEditedItemTo(item: TorrentDownloadItem) {
        val edited = editedDownloadItem.value
        item.withCredentials(edited)
        item.folder = edited.folder
        item.name = edited.name
        item.speedLimit = edited.speedLimit
    }

    override fun downloadSizeToStringSource(downloadSize: DownloadSize.Bytes): StringSource =
        downloadSize.asStringSource(units.sizeUnit.value)
}
