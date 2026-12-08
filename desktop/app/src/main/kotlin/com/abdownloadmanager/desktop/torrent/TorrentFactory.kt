package com.abdownloadmanager.desktop.torrent

import com.abdownloadmanager.desktop.ytdlp.YtDlpFactory
import ir.amirab.downloader.connection.proxy.ProxyStrategy
import ir.amirab.downloader.connection.proxy.ProxyStrategyProvider
import ir.amirab.downloader.downloaditem.torrent.TorrentException
import ir.amirab.downloader.downloaditem.torrent.TorrentTool
import ir.amirab.downloader.torrent.Aria2Installer
import ir.amirab.downloader.torrent.ExternalAria2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * MyIDM: aria2c with the app's settings. `.torrent` links are loaded by the app through its proxy; the BitTorrent traffic
 * of aria2 itself does not use the proxy (D-034).
 */
object TorrentFactory {
    private const val MAX_TORRENT_FILE = 50L * 1024 * 1024

    fun create(
        toolsFolder: File,
        dataFolder: File,
        client: Lazy<OkHttpClient>,
        proxyProvider: Lazy<ProxyStrategyProvider>,
        options: Lazy<TorrentOptionsStorage>,
    ): TorrentTool {
        val proxies by proxyProvider
        val installer by lazy {
            Aria2Installer(toolsFolder) { clientFor(client.value, proxies, "https://github.com/") }
        }
        return ExternalAria2(
            dataFolder = dataFolder,
            executable = {
                val (file, failure) = installer.findOrInstall()
                file ?: throw TorrentException.NotAvailable(failure?.message)
            },
            settings = { options.value.current().toSettings() },
            fetch = { url -> fetch(clientFor(client.value, proxies, url), url) },
        )
    }

    private fun clientFor(client: OkHttpClient, proxies: ProxyStrategyProvider, url: String): OkHttpClient =
        // a proxy script is not supported by the helper, the client's own selector is used then
        if (proxies.getProxyStrategyFor(url) is ProxyStrategy.ByScript) client
        else YtDlpFactory.clientFor(client, proxies, url)

    private suspend fun fetch(client: OkHttpClient, url: String): ByteArray = runInterruptible(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for the torrent file")
            val body = response.body
            if (body.contentLength() > MAX_TORRENT_FILE) throw TorrentException.BadTorrent("the file is too big")
            body.byteStream().use { input ->
                val bytes = input.readNBytes(MAX_TORRENT_FILE.toInt() + 1)
                if (bytes.size > MAX_TORRENT_FILE) throw TorrentException.BadTorrent("the file is too big")
                bytes
            }
        }
    }
}
