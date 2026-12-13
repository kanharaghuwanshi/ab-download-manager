package com.abdownloadmanager.desktop.pages.settings

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.pages.settings.SettingSection.*
import com.abdownloadmanager.desktop.progresswidget.ProgressWidgetOptionsStorage
import com.abdownloadmanager.desktop.progresswidget.ProgressWidgetSettingsUi
import com.abdownloadmanager.desktop.repository.AppRepository
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.storage.PageStatesStorage
import com.abdownloadmanager.desktop.utils.renderapi.CustomRenderApi
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pagemanager.PerHostSettingsPageManager
import com.abdownloadmanager.shared.settings.BaseSettingsComponent
import com.abdownloadmanager.shared.settings.CommonSettings
import com.abdownloadmanager.shared.storage.impl.DNSStorage
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.util.proxy.ProxyManager
import com.abdownloadmanager.shared.util.queue.QueueOptionsStorage
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.arkivanov.decompose.ComponentContext
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.localizationmanager.LanguageManager
import ir.amirab.util.flow.mapStateFlow
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.flow.*
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.milliseconds

sealed class SettingSection(
    val icon: IconSource,
    val name: StringSource,
) {
    data object Appearance :
        SettingSection(MyIcons.appearance, Res.string.appearance.asStringSource())

    data object Network : SettingSection(MyIcons.network, Res.string.network.asStringSource())
    data object DownloadEngine :
        SettingSection(MyIcons.downloadEngine, Res.string.download_engine.asStringSource())

    data object BrowserIntegration :
        SettingSection(MyIcons.earth, Res.string.browser_integration.asStringSource())

    // MyIDM: post-download actions (D-035)
    data object AfterDownload : SettingSection(MyIcons.zipFile, "After Download".asStringSource())

    // MyIDM: phone / LAN access (D-036)
    data object PhoneAccess : SettingSection(MyIcons.qrCode, "Phone Access".asStringSource())

    // MyIDM: own updater (D-047)
    data object Updates : SettingSection(MyIcons.refresh, "Updates".asStringSource())
}

interface SettingSectionGetter {
    operator fun get(key: SettingSection): List<ConfigurableGroup>
}

class DesktopSettingsComponent(
    ctx: ComponentContext,
    val perHostSettingsPageManager: PerHostSettingsPageManager,
) : BaseSettingsComponent(ctx),
    KoinComponent {
    private val appSettings by inject<AppSettingsStorage>()
    private val pageStorage by inject<PageStatesStorage>()
    private val appRepository by inject<AppRepository>()
    private val proxyManager by inject<ProxyManager>()
    private val dNSStorage by inject<DNSStorage>()
    private val themeManager by inject<ThemeManager>()
    private val languageManager by inject<LanguageManager>()
    private val fontManager by inject<FontManager>()
    private val customRenderApi by inject<CustomRenderApi>()
    private val queueOptions by inject<QueueOptionsStorage>()
    private val torrentOptions by inject<com.abdownloadmanager.desktop.torrent.TorrentOptionsStorage>()
    private val sizeAndSpeedUnits by inject<com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider>()
    private val postDownloadOptions by inject<com.abdownloadmanager.desktop.postaction.PostDownloadOptionsStorage>()
    private val categoryManager by inject<com.abdownloadmanager.shared.util.category.CategoryManager>()
    private val pageButtonOptions by inject<com.abdownloadmanager.desktop.pagebutton.PageButtonOptionsStorage>()
    private val progressWidgetOptions by inject<ProgressWidgetOptionsStorage>()
    private val updateOptions by inject<com.abdownloadmanager.desktop.update.UpdateOptionsStorage>()
    private val remoteAccess by inject<com.abdownloadmanager.desktop.remote.RemoteAccessManager>()
    private fun title(text: String) = MutableStateFlow<StringSource?>(text.asStringSource())
    private val allConfigs = object : SettingSectionGetter {
        override operator fun get(key: SettingSection): List<ConfigurableGroup> {
            return when (key) {
                // MyIDM: titled sections instead of many small untitled groups
                Appearance -> listOf(
                    ConfigurableGroup(
                        groupTitle = title("Theme"),
                        mainConfigurable = CommonSettings.themeConfig(themeManager, scope),
                        nestedVisible = themeManager.currentThemeInfo.mapStateFlow {
                            it.id == ThemeManager.systemThemeInfo.id
                        },
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.defaultDarkThemeConfig(themeManager, scope),
                            CommonSettings.defaultLightThemeConfig(themeManager, scope),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = title("Language and display"),
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.languageConfig(languageManager, scope),
                            DesktopSettings.fontConfig(fontManager, scope),
                            CommonSettings.uiScaleConfig(appSettings),
                            DesktopSettings.useNativeMenuBarConfig(appSettings),
                            DesktopSettings.mergeTopBarWithTitleBarConfig(appSettings),
                            CommonSettings.showIconLabels(appSettings),
                            CommonSettings.useRelativeDateTime(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = title("Startup"),
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.autoStartConfig(appSettings),
                            DesktopSettings.useSystemTray(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = title("Units"),
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.sizeUnit(appRepository, scope),
                            CommonSettings.speedUnit(appRepository, scope),
                            CommonSettings.useAverageSpeedConfig(appRepository),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = title("Download windows"),
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.autoShowDownloadProgressWindow(appSettings),
                            CommonSettings.showDownloadFinishWindow(appSettings),
                            QueueSettings.queueDoneNotification(queueOptions),
                        )
                    ),
                    ProgressWidgetSettingsUi.group(progressWidgetOptions),
                    ConfigurableGroup(
                        groupTitle = title("Sounds"),
                        mainConfigurable = CommonSettings.playSoundNotification(appSettings),
                        nestedVisible = appSettings.notificationSound,
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.generalNotificationSound(appSettings),
                            CommonSettings.errorNotificationSound(appSettings),
                            CommonSettings.successNotificationSound(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = title("Advanced"),
                        nestedConfigurable = listOfNotNull(
                            DesktopSettings.renderApi(customRenderApi),
                        )
                    ),
                )

                Network -> listOf(
                    ConfigurableGroup(
                        groupTitle = title("Connection"),
                        nestedConfigurable = listOf(
                            CommonSettings.proxyConfig(proxyManager),
                            CommonSettings.dnsConfig(dNSStorage),
                            CommonSettings.userAgent(appSettings),
                            CommonSettings.ignoreSSLCertificates(appSettings),
                        )
                    )
                )

                // MyIDM
                AfterDownload -> com.abdownloadmanager.desktop.postaction.PostDownloadSettingsUi.groups(
                    postDownloadOptions, categoryManager.getCategories(), scope,
                )

                PhoneAccess -> com.abdownloadmanager.desktop.remote.RemoteSettingsUi.groups(remoteAccess)

                SettingSection.Updates -> com.abdownloadmanager.desktop.update.UpdateSettingsUi.groups(updateOptions)

                BrowserIntegration -> listOf(
                    ConfigurableGroup(
                        groupTitle = title("Connection with the browser"),
                        nestedConfigurable = listOf(
                            CommonSettings.browserIntegrationEnabled(appRepository),
                            CommonSettings.browserIntegrationPort(appRepository),
                            CommonSettings.apiAuthEnabled(appRepository),
                            CommonSettings.apiAuthKey(appRepository),
                        )
                    ),
                    // MyIDM (D-040)
                    ConfigurableGroup(
                        groupTitle = title("Page buttons"),
                        nestedConfigurable = listOf(
                            com.abdownloadmanager.desktop.pagebutton.PageButtonSettingsUi.showAddDialog(pageButtonOptions),
                        )
                    ),
                )

                DownloadEngine -> listOf(
                    ConfigurableGroup(
                        groupTitle = title("Speed and connections"),
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.useSpeedLimitConfig(appRepository),
                            CommonSettings.speedLimitConfig(appRepository),
                            CommonSettings.threadCountConfig(appRepository),
                            CommonSettings.maxConcurrentDownloads(appRepository),
                            CommonSettings.maxDownloadRetryCount(appRepository),
                            CommonSettings.dynamicPartDownloadConfig(appRepository),
                            CommonSettings.minPartSize(appRepository),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = title("Files"),
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.defaultDownloadFolderConfig(appSettings),
                            CommonSettings.useCategoryByDefault(appSettings),
                            CommonSettings.useServerLastModified(appRepository),
                            CommonSettings.trackDeletedFilesOnDisk(appRepository),
                            CommonSettings.appendExtensionToIncompleteDownloads(appRepository),
                            CommonSettings.deletePartialFileOnDownloadCancellation(appSettings),
                            CommonSettings.useSparseFileAllocation(appRepository),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = title("Adding downloads"),
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.perHostSettings(perHostSettingsPageManager),
                            CommonSettings.blockAddWhenLoading(appSettings),
                        )
                    ),
                    // MyIDM
                    QueueSettings.globalScheduler(queueOptions),
                    com.abdownloadmanager.desktop.torrent.TorrentSettingsUi.group(torrentOptions, sizeAndSpeedUnits, scope),
                )
            }
        }
    }

    fun toFront() {
        sendEffect(Effects.BringToFront)
    }

    val settingsPageStateToPersist = MutableStateFlow(pageStorage.settingsPageStorage.value)
    private val _windowSize = settingsPageStateToPersist.mapTwoWayStateFlow(
        map = {
            it.windowSize.let { (x, y) ->
                DpSize(x.dp, y.dp)
            }
        },
        unMap = {
            copy(
                windowSize = it.width.value to it.height.value
            )
        }
    )
    val windowSize = _windowSize.asStateFlow()
    fun setWindowSize(dpSize: DpSize) {
        _windowSize.value = dpSize
    }

    init {
        settingsPageStateToPersist
            .debounce(500.milliseconds)
            .onEach { newValue ->
                pageStorage.settingsPageStorage.update { newValue }
            }.launchIn(scope)
    }

    var pages = listOf(
        Appearance,
        DownloadEngine,
        Network,
        BrowserIntegration,
        AfterDownload,
        PhoneAccess,
        SettingSection.Updates,
    )
    /** a line is drawn after these in the list of pages */
    val lastPagesOfGroups = setOf<SettingSection>(Network)
    private val _currentPage: MutableStateFlow<SettingSection> = MutableStateFlow(Appearance)
    val currentPage: StateFlow<SettingSection> = _currentPage.asStateFlow()
    fun setCurrentPage(section: SettingSection) {
        _searchText.value = ""
        _currentPage.value = section
        _configurables.value = allConfigs[section]
    }

    // MyIDM: search in the settings of all pages
    private val _searchText = MutableStateFlow("")
    val searchText = _searchText.asStateFlow()
    private var searchIndex: List<Pair<SettingSection, List<ConfigurableGroup>>> = emptyList()

    fun search(text: String) {
        val wasSearching = _searchText.value.isNotBlank()
        _searchText.value = text
        if (text.isBlank()) {
            // new items: some pages keep their own copy of the values while they are open
            if (wasSearching) _configurables.value = allConfigs[currentPage.value]
            return
        }
        if (!wasSearching) searchIndex = pages.map { it to allConfigs[it] }
        val query = text.trim()
        _configurables.value = searchIndex.mapNotNull { (page, groups) ->
            val found = groups.flatMap { group ->
                listOfNotNull(group.mainConfigurable) +
                        if (group.nestedVisible.value) group.nestedConfigurable else emptyList()
            }.filter {
                it.visible.value &&
                        (it.title.getString().contains(query, true) || it.description.getString().contains(query, true))
            }
            if (found.isEmpty()) null
            else ConfigurableGroup(groupTitle = MutableStateFlow(page.name), nestedConfigurable = found)
        }
    }

    private val _configurables = MutableStateFlow(
        allConfigs[currentPage.value]
    )
    override val configurables = _configurables.asStateFlow()

    sealed interface Effects : BaseSettingsComponent.Effects.Platform {
        data object BringToFront : Effects
    }
}
