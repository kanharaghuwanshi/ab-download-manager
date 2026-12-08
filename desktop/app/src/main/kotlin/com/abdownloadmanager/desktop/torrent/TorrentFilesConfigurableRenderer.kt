package com.abdownloadmanager.desktop.torrent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.shared.downloaderinui.torrent.TorrentFilesConfigurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.isConfigEnabled
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes

/** MyIDM: a check box for each file of a torrent */
object TorrentFilesConfigurableRenderer : ConfigurableRenderer<TorrentFilesConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: TorrentFilesConfigurable, configurableUiProps: ConfigurableUiProps) {
        val selection by configurable.stateFlow.collectAsState()
        val files by configurable.files.collectAsState()
        val enabled = isConfigEnabled()
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = { TitleAndDescription(configurable) },
            value = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(configurable.summary(selection).rememberString(), fontSize = myTextSizes.base)
                    if (files.size > 1) {
                        Spacer(Modifier.width(8.dp))
                        CheckBox(
                            value = selection == null,
                            enabled = enabled,
                            onValueChange = { configurable.selectAll(it) },
                        )
                    }
                }
            },
            nestedContent = {
                if (files.size > 1) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp).padding(top = 4.dp)) {
                        items(files, key = { it.index }) { file ->
                            val checked = configurable.isSelected(selection, file.index)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = enabled) { configurable.toggle(file.index) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CheckBox(
                                    value = checked,
                                    enabled = enabled,
                                    onValueChange = { configurable.toggle(file.index) },
                                )
                                Text(
                                    file.pathString,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.MiddleEllipsis,
                                    fontSize = myTextSizes.base,
                                )
                                Text(configurable.sizeText(file.length), fontSize = myTextSizes.sm)
                            }
                        }
                    }
                }
            },
        )
    }
}
