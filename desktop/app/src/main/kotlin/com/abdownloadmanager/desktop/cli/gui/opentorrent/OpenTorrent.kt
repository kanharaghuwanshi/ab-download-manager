package com.abdownloadmanager.desktop.cli.gui.opentorrent

import com.abdownloadmanager.desktop.utils.singleInstance.SingleInstanceManager
import com.abdownloadmanager.integration.model.AddDownloadsFromIntegration
import com.abdownloadmanager.integration.model.TorrentCredentialsFromIntegration
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.validate
import ir.amirab.downloader.downloaditem.torrent.TorrentLinks
import java.io.File

/**
 * MyIDM: what Windows runs for a magnet link or a `.torrent` file (see TorrentLinkHandler). Starts the app if needed and
 * opens its add dialog with the link; nothing is downloaded before the user confirms.
 */
class OpenTorrent : SuspendingCliktCommand(NAME) {
    val link by argument("link").validate {
        require(TorrentLinks.isTorrentLink(it)) { "not a magnet link or .torrent file" }
    }

    override fun help(context: Context) = "Open a magnet link or a .torrent file in the add dialog"

    override suspend fun run() {
        // a relative path from a shell is meant from where it was started
        val absolute = TorrentLinks.localFile(link)?.let { link } ?: File(link).takeIf {
            it.name.endsWith(".torrent", ignoreCase = true) && it.isFile
        }?.absolutePath ?: link
        SingleInstanceManager.get().awokenAppIPCService().getService().useService {
            it.addDownloadByGui(AddDownloadsFromIntegration(items = listOf(TorrentCredentialsFromIntegration(absolute))))
        }
    }

    companion object {
        const val NAME = "open-torrent"
    }
}
