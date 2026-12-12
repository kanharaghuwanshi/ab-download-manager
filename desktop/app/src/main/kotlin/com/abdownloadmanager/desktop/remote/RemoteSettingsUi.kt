package com.abdownloadmanager.desktop.remote

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.integration.remote.RemoteServerStatus
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.IntConfigurable
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.asToggledStringSource
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrColors
import io.github.alexzhirkevich.qrose.options.solid
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * MyIDM: the QR code to pair a phone (D-036). [backedBy] is the address of this PC put into the QR code; [addresses] are
 * the ones found when the settings page was opened.
 */
class RemotePairingConfigurable(
    backedBy: MutableStateFlow<String>,
    val addresses: List<String>,
    val status: StateFlow<RemoteServerStatus>,
    val port: StateFlow<Int>,
    val token: StateFlow<String>,
    val urlOf: (address: String, port: Int, token: String) -> String,
    val renewToken: () -> Unit,
    val setPort: (Int) -> Unit,
    visible: StateFlow<Boolean>,
) : Configurable<String>(
    title = "Pair a phone".asStringSource(),
    description = ("Scan the code with the phone's camera; the phone must be on the same Wi-Fi / network. " +
            "The link holds a secret token: don't share it. \"New token\" unpairs every phone.").asStringSource(),
    backedBy = backedBy,
    describe = { "".asStringSource() },
    visible = visible,
) {
    object Key : Configurable.Key

    override fun getKey() = Key
}

object RemotePairingConfigurableRenderer : ConfigurableRenderer<RemotePairingConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: RemotePairingConfigurable, configurableUiProps: ConfigurableUiProps) {
        val address by configurable.stateFlow.collectAsState()
        val status by configurable.status.collectAsState()
        val port by configurable.port.collectAsState()
        val token by configurable.token.collectAsState()
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = { TitleAndDescription(configurable) },
            value = {
                val text = when (val s = status) {
                    RemoteServerStatus.Off -> "Starting…"
                    is RemoteServerStatus.Running -> "Running on port ${s.port}"
                    is RemoteServerStatus.PortInUse -> "Not running"
                    is RemoteServerStatus.Failed -> "Could not start: ${s.message}"
                }
                Text(
                    text,
                    fontSize = myTextSizes.base,
                    color = if (status is RemoteServerStatus.Failed) myColors.error else Color.Unspecified,
                )
            },
            nestedContent = {
                (status as? RemoteServerStatus.PortInUse)?.let { busy ->
                    PortInUseMessage(busy, configurable.setPort)
                    return@ConfigTemplate
                }
                if (configurable.addresses.isEmpty()) {
                    Text(
                        "No local network address found. Is the PC connected to Wi-Fi or a network cable?",
                        fontSize = myTextSizes.base,
                        color = myColors.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    return@ConfigTemplate
                }
                if (configurable.addresses.size > 1) {
                    Row(
                        Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Address:", fontSize = myTextSizes.base)
                        for (option in configurable.addresses) {
                            val selected = option == address
                            Text(
                                option,
                                fontSize = myTextSizes.base,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) myColors.primary / 0.25f else myColors.surface)
                                    .clickable { configurable.set(option) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                val url = configurable.urlOf(address, port, token)
                val painter = rememberQrCodePainter(
                    data = url,
                    colors = QrColors(
                        dark = QrBrush.solid(Color.Black),
                        light = QrBrush.solid(Color.White),
                    ),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painter,
                        contentDescription = "QR code",
                        modifier = Modifier
                            .size(160.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White)
                            .padding(8.dp),
                    )
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Or open this link on the phone:", fontSize = myTextSizes.base)
                        SelectionContainer {
                            Text(url, fontSize = myTextSizes.sm)
                        }
                        Text(
                            "The first time, Windows may ask to allow the app on the network: allow it for private networks.",
                            fontSize = myTextSizes.sm,
                        )
                        ActionButton(
                            text = "New token",
                            onClick = configurable.renewToken,
                        )
                    }
                }
            },
        )
    }
}

/** shown in place of the QR code, which would point to a page that isn't there */
@Composable
private fun PortInUseMessage(status: RemoteServerStatus.PortInUse, setPort: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(myColors.warning / 0.12f)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Port ${status.port} is already in use",
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Another app, or MyIDM's own browser integration, is using it. Nothing is broken: " +
                        "choose a different port and the phone page starts by itself.",
                fontSize = myTextSizes.base,
            )
        }
        status.freePort?.let { free ->
            ActionButton(text = "Use port $free", onClick = { setPort(free) })
        }
    }
}

/** MyIDM: Settings > Phone Access (D-036) */
object RemoteSettingsUi {
    fun groups(manager: RemoteAccessManager): List<ConfigurableGroup> {
        val options = manager.options
        val addresses = manager.addresses()
        val selected = MutableStateFlow(addresses.firstOrNull() ?: "127.0.0.1")
        return listOf(
            ConfigurableGroup(
                groupTitle = MutableStateFlow("Phone access".asStringSource()),
                nestedConfigurable = listOf(
                    BooleanConfigurable(
                        title = "Control from phones on this network".asStringSource(),
                        description = ("A small web page to see downloads, add links, pause and resume, start queues " +
                                "and set the speed limit from a phone's browser. Only devices on the local network, and " +
                                "only with the token from the QR code. The browser integration port stays local.")
                            .asStringSource(),
                        backedBy = options.enabled,
                        renderMode = BooleanConfigurable.RenderMode.Switch,
                        describe = { it.asToggledStringSource() },
                    ),
                    IntConfigurable(
                        title = "Port".asStringSource(),
                        description = "Port of the phone page (not the browser integration port)".asStringSource(),
                        backedBy = options.port,
                        describe = { "Port $it".asStringSource() },
                        range = 1024..65535,
                        enabled = options.enabled,
                    ),
                    RemotePairingConfigurable(
                        backedBy = selected,
                        addresses = addresses,
                        status = manager.status,
                        port = options.port,
                        token = options.token,
                        urlOf = { address, port, token -> manager.pairingUrl(address, port, token) },
                        renewToken = manager::renewToken,
                        setPort = { options.port.value = it },
                        visible = options.enabled,
                    ),
                )
            )
        )
    }
}
