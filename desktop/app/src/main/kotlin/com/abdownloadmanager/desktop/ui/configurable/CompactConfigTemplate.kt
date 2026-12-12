package com.abdownloadmanager.desktop.ui.configurable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.Help
import com.abdownloadmanager.shared.ui.configurable.isConfigEnabled
import com.abdownloadmanager.shared.ui.configurable.item.DnsConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.IntConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ProxyConfigurable
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.ui.widget.compact.LocalCompactControls
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import ir.amirab.util.ifThen

/** every control ends at the same right edge; selects and text fields share this width */
private val CompactFieldWidth = 220.dp

/** minimum width of a select in a settings row */
@Composable
fun configSpinnerMinWidth(): Dp = if (LocalCompactControls.current) CompactFieldWidth else 160.dp

/** MyIDM: what the setting does is written under its title; "?" only when it doesn't fit in two lines */
@Composable
internal fun <T> CompactTitleAndDescription(cfg: Configurable<T>) {
    val description = cfg.description.rememberString()
    var overflows by remember(description) { mutableStateOf(false) }
    val value = cfg.backedBy.collectAsState().value
    val status = remember(cfg, value) { cfg.describe(value) }.rememberString()
        .takeIf { it.isNotBlank() && cfg.statusAddsInformation(value, it) }
    Column(
        Modifier.ifThen(!isConfigEnabled()) { alpha(0.5f) },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                cfg.title.rememberString(),
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f, false),
            )
            if (overflows) Help(cfg = cfg)
        }
        WithContentAlpha(0.6f) {
            if (description.isNotBlank()) {
                Text(
                    description,
                    fontSize = myTextSizes.base,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { overflows = it.hasVisualOverflow },
                )
            }
        }
        if (status != null) {
            WithContentAlpha(0.85f) {
                Text(status, fontSize = myTextSizes.base)
            }
        }
    }
}

/** most controls show their value themselves; these don't (a button), or their text says more than the number */
private fun <T> Configurable<T>.statusAddsInformation(value: T, status: String): Boolean = when (this) {
    is ProxyConfigurable, is DnsConfigurable -> true
    is IntConfigurable -> value.toString() !in status || '\n' in status
    else -> false
}

@Composable
internal fun CompactConfigTemplate(
    modifier: Modifier,
    title: @Composable ColumnScope.() -> Unit,
    value: @Composable ColumnScope.() -> Unit,
    nestedContent: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), content = title)
            Column(
                Modifier.widthIn(max = CompactFieldWidth),
                horizontalAlignment = Alignment.End,
                content = value,
            )
        }
        Column(Modifier.fillMaxWidth(), content = nestedContent)
    }
}
