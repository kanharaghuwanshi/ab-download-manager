package com.abdownloadmanager.shared.downloaderinui.ytdlp

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkCheckerFactory
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadInputs
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadUiChecker
import com.abdownloadmanager.shared.ui.configurable.item.FileChecksumConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ToggleableSpeedLimitConfigurable
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.EmptyStringSource
import com.abdownloadmanager.shared.util.FileChecksum
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import ir.amirab.downloader.downloaditem.DownloadJobExtraConfig
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloadItem
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpInfo
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

class YtDlpNewDownloadUiChecker(
    initCredentials: YtDlpCredentials,
    linkCheckerFactory: LinkCheckerFactory<YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes, YtDlpLinkChecker>,
    initialFolder: String,
    initialName: String,
    downloadSystem: DownloadSystem,
    scope: CoroutineScope,
) : NewDownloadUiChecker<YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes, YtDlpLinkChecker>(
    initialCredentials = initCredentials,
    linkCheckerFactory = linkCheckerFactory,
    initialFolder = initialFolder,
    initialName = initialName,
    downloadSystem = downloadSystem,
    scope = scope,
) {
    init {
        linkChecker.videoName.onEach { videoName ->
            if (videoName != null) name.update { it.ifBlank { videoName } }
        }.launchIn(scope)
        credentials.onEach { current ->
            name.update { YtDlpNames.withExtensionFor(it, current) }
        }.launchIn(scope)
    }
}

class YtDlpNewDownloadInputs(
    checker: YtDlpNewDownloadUiChecker,
    private val sizeAndSpeedUnitProvider: SizeAndSpeedUnitProvider,
    scope: CoroutineScope,
) : NewDownloadInputs<YtDlpDownloadItem, YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes, YtDlpLinkChecker>(checker) {
    private val speedLimit = MutableStateFlow(0L)
    private val fileChecksum = MutableStateFlow(null as FileChecksum?)

    override val downloadItem: StateFlow<YtDlpDownloadItem> = combineStateFlows(
        credentials, folder, name, speedLimit, fileChecksum,
    ) { credentials, folder, name, speedLimit, fileChecksum ->
        YtDlpDownloadItem(
            id = -1,
            folder = folder,
            name = name,
            link = credentials.link,
            dateAdded = openedTime,
            speedLimit = speedLimit,
            fileChecksum = fileChecksum?.toString(),
        ).withCredentials(credentials)
    }
    override val downloadJobConfig: StateFlow<DownloadJobExtraConfig?> = MutableStateFlow(null)

    override fun applyHostSettingsToExtraConfig(extraConfig: PerHostSettingsItem) {
        extraConfig.speedLimit?.let { speedLimit.value = it }
    }

    override val configurableList = listOf(
        YtDlpFormatConfigurable(checker.responseInfo, credentials, scope).configurable,
        ToggleableSpeedLimitConfigurable(
            Res.string.download_item_settings_speed_limit.asStringSource(),
            Res.string.download_item_settings_speed_limit_description.asStringSource(),
            backedBy = speedLimit,
            describe = {
                if (it == 0L) Res.string.unlimited.asStringSource()
                else convertPositiveSpeedToHumanReadable(it, sizeAndSpeedUnitProvider.speedUnit.value).asStringSource()
            }
        ),
        FileChecksumConfigurable(
            Res.string.download_item_settings_file_checksum.asStringSource(),
            Res.string.download_item_settings_file_checksum_description.asStringSource(),
            backedBy = fileChecksum,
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

    override fun downloadSizeToStringSource(downloadSize: DownloadSize.Bytes): StringSource =
        downloadSize.asStringSource(sizeAndSpeedUnitProvider.sizeUnit.value)
}
