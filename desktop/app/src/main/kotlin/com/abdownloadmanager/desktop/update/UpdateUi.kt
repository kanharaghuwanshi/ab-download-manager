package com.abdownloadmanager.desktop.update

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.window.custom.CustomWindow
import com.abdownloadmanager.desktop.window.custom.WindowIcon
import com.abdownloadmanager.desktop.window.custom.rememberWindowController
import com.abdownloadmanager.selfupdate.UpdateService
import com.abdownloadmanager.selfupdate.UpdateState
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.theme.myMarkdownColors
import com.abdownloadmanager.shared.ui.theme.myMarkdownTypography
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.ui.widget.compact.*
import com.abdownloadmanager.shared.util.asToggledStringSource
import com.abdownloadmanager.shared.util.ui.MultiplatformVerticalScrollbar
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.needScroll
import com.abdownloadmanager.shared.util.ui.theme.LocalUiScale
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import com.mikepenz.markdown.compose.Markdown
import ir.amirab.util.URLOpener
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.desktop.screen.applyUiScale
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.DateFormat
import java.util.Date

// MyIDM (D-047): everything here shows UpdateService.state, nothing keeps its own copy

private const val WEBSITE = "https://myidm.vercel.app"

private val toFront = MutableStateFlow(0)

/** also brings the window back when it is already open behind others */
fun showUpdateWindow() {
    Updates.service.windowOpen.value = true
    toFront.value++
}

@Composable
fun UpdateWindow() {
    val service = Updates.service
    val open by service.windowOpen.collectAsState()
    if (!open) return
    val windowState = rememberWindowState(
        initialBoundsProvider = WindowBoundsProvider(
            sizeProvider = WindowSizeProvider.Fixed(DpSize(500.dp, 420.dp).applyUiScale(LocalUiScale.current)),
            positionProvider = WindowPositionProvider.CenteredOnScreen,
        )
    )
    CustomWindow(
        state = windowState,
        // closing is "remind me later": the popup comes back after a day
        onCloseRequest = service::remindLater,
        windowController = rememberWindowController(title = "Updates"),
        minSize = DpSize(420.dp, 300.dp),
    ) {
        WindowIcon(MyIcons.appIcon)
        val request by toFront.collectAsState()
        LaunchedEffect(request) {
            windowState.requestMinimized(false)
            window.toFront()
        }
        val state by service.state.collectAsState()
        Column(Modifier.fillMaxSize()) {
            Header(state)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                (state as? UpdateState.WithUpdate)?.let { ReleaseNotes(it.manifest.notes) }
            }
            Progress(state)
            UiDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) { Buttons(service, state) }
        }
    }
}

@Composable
private fun Header(state: UpdateState) {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MyIcon(MyIcons.appIcon, null, Modifier.size(36.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(titleOf(state), fontSize = myTextSizes.lg, fontWeight = FontWeight.SemiBold)
            WithContentAlpha(0.65f) {
                val details = (state as? UpdateState.WithUpdate)?.manifest?.let { " → ${it.version}  ·  ${it.date}" }
                Text("Installed: ${AppInfo.version}${details.orEmpty()}", fontSize = myTextSizes.sm)
            }
        }
    }
}

@Composable
private fun ReleaseNotes(notes: String) {
    val scroll = rememberScrollState()
    val adapter = rememberScrollbarAdapter(scroll)
    Row(Modifier.fillMaxSize()) {
        Markdown(
            content = notes.ifBlank { "No release notes." },
            modifier = Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 4.dp),
            colors = myMarkdownColors(),
            typography = myMarkdownTypography(),
        )
        if (adapter.needScroll()) {
            MultiplatformVerticalScrollbar(modifier = Modifier.fillMaxHeight().padding(4.dp), adapter = adapter)
        }
    }
}

@Composable
private fun Progress(state: UpdateState) {
    val (text, isError) = detailsOf(state) ?: return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (state is UpdateState.Downloading) {
            UiProgressBar(state.done.toFloat() / state.total, Modifier.fillMaxWidth())
        }
        Text(text, fontSize = myTextSizes.sm, color = if (isError) myColors.error else myColors.onBackground)
    }
}

@Composable
private fun Buttons(service: UpdateService, state: UpdateState) {
    when (state) {
        is UpdateState.Available -> {
            UiButton("Skip This Version", service::skipVersion, variant = ButtonVariant.Ghost)
            UiButton("Remind Me Later", service::remindLater)
            if (service.canInstall) {
                val text = if (state.error != null) "Try Again" else if (state.downloaded > 0) "Resume Download" else "Update Now"
                UiButton(text, service::download, variant = ButtonVariant.Primary)
            } else {
                UiButton("Open Download Page", { URLOpener.openUrl(WEBSITE) }, variant = ButtonVariant.Primary)
            }
        }

        is UpdateState.Downloading -> {
            UiButton("Pause", service::pauseDownload)
            UiButton("Continue in Background", { service.windowOpen.value = false }, variant = ButtonVariant.Primary)
        }

        is UpdateState.Ready -> {
            UiButton("Remind Me Later", service::remindLater)
            UiButton("Restart & Update", service::installAndRestart, variant = ButtonVariant.Primary)
        }

        is UpdateState.CheckFailed -> {
            UiButton("Close", { service.windowOpen.value = false })
            UiButton("Try Again", service::checkNow, variant = ButtonVariant.Primary)
        }

        else -> UiButton("Close", { service.windowOpen.value = false })
    }
}

private fun titleOf(state: UpdateState): String = when (state) {
    UpdateState.Idle -> "Not checked yet"
    UpdateState.Checking -> "Checking for updates…"
    UpdateState.UpToDate -> "MyIDM is up to date"
    is UpdateState.CheckFailed -> "Could not check for updates"
    is UpdateState.Available -> "Update available"
    is UpdateState.Downloading -> "Downloading the update"
    is UpdateState.Verifying -> "Verifying the update…"
    is UpdateState.Ready -> "Ready to install"
    is UpdateState.Installing -> "Closing MyIDM to install the update…"
}

/** text and whether it is an error */
private fun detailsOf(state: UpdateState): Pair<String, Boolean>? = when (state) {
    is UpdateState.CheckFailed -> state.message to true
    is UpdateState.Available -> {
        val error = state.error
        when {
            error != null -> error to true
            !Updates.service.canInstall -> "This copy was not set up by the installer, so it can't update itself." to false
            state.downloaded > 0 -> "Paused at ${megabytes(state.downloaded)}." to false
            else -> null
        }
    }

    is UpdateState.Downloading -> {
        val speed = if (state.speed > 0) "  ·  ${megabytes(state.speed)}/s" else ""
        "${state.done * 100 / state.total}%  ·  ${megabytes(state.done)} of ${megabytes(state.total)}$speed" to false
    }

    is UpdateState.Ready -> ("Downloaded, signature and checksum verified. Running downloads are paused; " +
            "MyIDM opens again after the update. Your downloads and settings are kept.") to false

    else -> null
}

private fun megabytes(bytes: Long) = "%.1f MB".format(bytes / 1024.0 / 1024.0)

/** in the top bar, only while there is an update that was not skipped */
@Composable
fun UpdateBadge(modifier: Modifier = Modifier) {
    val state = Updates.service.badge.collectAsState().value ?: return
    val text = when (state) {
        is UpdateState.Downloading -> "Update ${state.done * 100 / state.total}%"
        is UpdateState.Ready -> "Restart to update"
        else -> "Update available"
    }
    UiBadge(
        text,
        modifier
            .padding(end = 8.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(role = Role.Button, onClick = ::showUpdateWindow),
        color = myColors.primary,
    )
}

class UpdateStatusConfigurable : Configurable<Unit>(
    title = "MyIDM ${AppInfo.version}".asStringSource(),
    description = "".asStringSource(),
    backedBy = MutableStateFlow(Unit),
    describe = { "".asStringSource() },
) {
    object Key : Configurable.Key

    override fun getKey() = Key
}

object UpdateStatusConfigurableRenderer : ConfigurableRenderer<UpdateStatusConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: UpdateStatusConfigurable, configurableUiProps: ConfigurableUiProps) {
        val service = Updates.service
        val state by service.state.collectAsState()
        val memory by service.memory.collectAsState()
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = { TitleAndDescription(configurable) },
            value = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state is UpdateState.WithUpdate) {
                        UiButton("Show Update", ::showUpdateWindow, variant = ButtonVariant.Primary)
                    }
                    UiButton(
                        "Check Now", service::checkNow,
                        enabled = state is UpdateState.Idle || state is UpdateState.UpToDate ||
                                state is UpdateState.CheckFailed || state is UpdateState.Available,
                    )
                }
            },
            nestedContent = {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val checked = memory.lastCheckedAt.takeIf { it > 0 }
                        ?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
                    val latest = (state as? UpdateState.WithUpdate)?.manifest?.version
                    Text(titleOf(state) + latest?.let { " ($it)" }.orEmpty(), fontSize = myTextSizes.base)
                    detailsOf(state)?.let { (text, isError) ->
                        Text(text, fontSize = myTextSizes.sm, color = if (isError) myColors.error else myColors.onBackground)
                    }
                    WithContentAlpha(0.65f) {
                        Text("Last checked: ${checked ?: "never"}", fontSize = myTextSizes.sm)
                    }
                }
            },
        )
    }
}

object UpdateSettingsUi {
    private fun title(text: String) = MutableStateFlow<StringSource?>(text.asStringSource())

    fun groups(options: UpdateOptionsStorage) = listOf(
        ConfigurableGroup(
            groupTitle = title("Version"),
            nestedConfigurable = listOf(UpdateStatusConfigurable()),
        ),
        ConfigurableGroup(
            groupTitle = title("Automatic updates"),
            nestedConfigurable = listOf(
                BooleanConfigurable(
                    title = "Check for updates automatically".asStringSource(),
                    description = "Once a day. Only the version information of the latest release is requested.".asStringSource(),
                    backedBy = options.autoCheck,
                    describe = { it.asToggledStringSource() },
                ),
                BooleanConfigurable(
                    title = "Download updates automatically".asStringSource(),
                    description = "In the background. Nothing is installed until you click \"Restart & Update\".".asStringSource(),
                    backedBy = options.autoDownload,
                    describe = { it.asToggledStringSource() },
                ),
                BooleanConfigurable(
                    title = "Show a window for new updates".asStringSource(),
                    description = "Off: only the badge in the top bar tells about an update.".asStringSource(),
                    backedBy = options.showPopup,
                    describe = { it.asToggledStringSource() },
                ),
            )
        ),
    )
}
