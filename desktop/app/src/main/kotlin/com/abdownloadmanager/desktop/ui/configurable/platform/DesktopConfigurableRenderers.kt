package com.abdownloadmanager.desktop.ui.configurable.platform

import com.abdownloadmanager.desktop.ui.configurable.platform.item.FontConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ProxyConfigurable
import com.abdownloadmanager.desktop.ui.configurable.platform.renderer.FontConfigurableRenderer
import com.abdownloadmanager.desktop.ui.configurable.comon.renderer.ProxyConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ContainsConfigurableRenderers

data class DesktopConfigurableRenderers(
    val fontConfigurableRenderer: ConfigurableRenderer<FontConfigurable>,
) : ContainsConfigurableRenderers {
    override fun getAllRenderers(): Map<Configurable.Key, ConfigurableRenderer<*>> {
        return mapOf(
            FontConfigurable.Key to fontConfigurableRenderer,
            // MyIDM
            com.abdownloadmanager.shared.downloaderinui.torrent.TorrentFilesConfigurable.Key to
                    com.abdownloadmanager.desktop.torrent.TorrentFilesConfigurableRenderer,
            com.abdownloadmanager.desktop.update.UpdateStatusConfigurable.Key to
                    com.abdownloadmanager.desktop.update.UpdateStatusConfigurableRenderer,
            com.abdownloadmanager.desktop.remote.RemotePairingConfigurable.Key to
                    com.abdownloadmanager.desktop.remote.RemotePairingConfigurableRenderer,
        )
    }
}

val PlatformConfigurableRenderersForDesktop = DesktopConfigurableRenderers(
    fontConfigurableRenderer = FontConfigurableRenderer,
)
