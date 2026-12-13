package com.abdownloadmanager.desktop.update

import androidx.datastore.core.DataStore
import arrow.optics.Lens
import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.utils.DetachedLauncher
import com.abdownloadmanager.desktop.utils.isAppInstalled
import com.abdownloadmanager.desktop.ytdlp.YtDlpFactory
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.selfupdate.ManifestVerifier
import com.abdownloadmanager.selfupdate.UpdateInstallation
import com.abdownloadmanager.selfupdate.UpdateService
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import ir.amirab.downloader.connection.proxy.ProxyStrategyProvider
import ir.amirab.util.compose.action.simpleAction
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.io.File

/** MyIDM (D-046). Kept in `config/options/updateOptions.json`. */
@Serializable
data class UpdateOptions(
    val autoCheck: Boolean = true,
    val autoDownload: Boolean = false,
    val showPopup: Boolean = true,
) {
    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

class UpdateOptionsStorage(dataStore: DataStore<UpdateOptions>) : ConfigBaseSettingsByJson<UpdateOptions>(dataStore) {
    val autoCheck = from(Lens(get = { it.autoCheck }, set = { s, v -> s.copy(autoCheck = v) }))
    val autoDownload = from(Lens(get = { it.autoDownload }, set = { s, v -> s.copy(autoDownload = v) }))
    val showPopup = from(Lens(get = { it.showPopup }, set = { s, v -> s.copy(showPopup = v) }))
}

/** connects [UpdateService] with the app */
object Updates : KoinComponent {
    private const val MANIFEST_URL = "https://github.com/kanharaghuwanshi/myidm/releases/latest/download/update.json"

    /** its private key is only on the release PC (docs/RELEASE.md); changing it cuts off every installed version */
    private const val PUBLIC_KEY = "MCowBQYDK2VwAyEAp0XGOaryDYrS83ij5RzXyGmx2UR+ZGiVLM1rmSFaw94="

    val service: UpdateService by lazy {
        val options = get<UpdateOptionsStorage>()
        val folder = AppInfo.definedPaths.updateDir.resolve("myidm").toFile()
        val installFolder = AppInfo.installationFolder?.let(::File)
            ?.takeIf { Platform.isWindows() && File(it, "uninstall.exe").exists() }
        UpdateService(
            currentVersion = AppInfo.version,
            folder = folder,
            manifestUrl = MANIFEST_URL,
            verifier = ManifestVerifier(PUBLIC_KEY),
            client = { YtDlpFactory.clientFor(get<OkHttpClient>(), get<ProxyStrategyProvider>(), MANIFEST_URL) },
            autoCheck = options.autoCheck,
            autoDownload = options.autoDownload,
            showPopup = options.showPopup,
            installation = installFolder?.let {
                UpdateInstallation(folder, it, File(AppInfo.mainExeFile!!).name) { executable, args ->
                    DetachedLauncher.launch(executable, *args.toTypedArray())
                }
            },
            scope = get<CoroutineScope>(),
            exitApp = { get<AppComponent>().exitApp() },
        )
    }

    /** builds run from source have a made-up version: they only check when asked */
    fun start() = service.start(automatic = AppInfo.isAppInstalled())
}

fun createUpdateAction() = simpleAction(
    title = Res.string.update_check_for_update.asStringSource(),
    icon = MyIcons.refresh,
) {
    Updates.service.windowOpen.value = true
    Updates.service.checkNow()
}
