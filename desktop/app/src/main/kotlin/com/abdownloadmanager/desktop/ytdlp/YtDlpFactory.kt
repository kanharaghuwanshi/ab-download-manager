package com.abdownloadmanager.desktop.ytdlp

import ir.amirab.downloader.connection.proxy.Proxy
import ir.amirab.downloader.connection.proxy.ProxyStrategy
import ir.amirab.downloader.connection.proxy.ProxyStrategyProvider
import ir.amirab.downloader.connection.proxy.ProxyType
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpException
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTool
import ir.amirab.downloader.ytdlp.ExternalYtDlp
import ir.amirab.downloader.ytdlp.YtDlpInstaller
import kotlinx.coroutines.CoroutineScope
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URLEncoder

/** MyIDM: yt-dlp with the app's settings. It must never go around the proxy that is set in the app. */
object YtDlpFactory {
    private const val RELEASE_HOST = "https://github.com/"

    fun create(
        toolsFolder: File,
        client: Lazy<OkHttpClient>,
        proxyProvider: Lazy<ProxyStrategyProvider>,
        scope: Lazy<CoroutineScope>,
    ): YtDlpTool {
        val proxies by proxyProvider
        val installer by lazy { YtDlpInstaller(toolsFolder, { clientFor(client.value, proxies) }, scope.value) }
        return ExternalYtDlp(
            toolsFolder = toolsFolder,
            command = {
                val (file, failure) = installer.findOrInstall()
                listOf(file?.path ?: throw YtDlpException.NotAvailable(failure?.message))
            },
            proxyEnvironment = { environmentOf(proxies.getProxyStrategyFor(it)) },
        )
    }

    private fun pacNotSupported(): Nothing = throw YtDlpException.Failed(
        "yt-dlp can't use a proxy script (PAC). Choose a manual or the system proxy in the settings."
    )

    internal fun environmentOf(strategy: ProxyStrategy): Map<String, String> = when (strategy) {
        // also not the one of the system
        ProxyStrategy.Direct -> mapOf("HTTP_PROXY" to "", "HTTPS_PROXY" to "", "ALL_PROXY" to "", "NO_PROXY" to "*")
        ProxyStrategy.UseSystem -> emptyMap()
        is ProxyStrategy.ManualProxy -> urlOf(strategy.proxy).let {
            mapOf("HTTP_PROXY" to it, "HTTPS_PROXY" to it, "ALL_PROXY" to it, "NO_PROXY" to "")
        }

        is ProxyStrategy.ByScript -> pacNotSupported()
    }

    private fun urlOf(proxy: Proxy): String {
        fun encode(text: String) = URLEncoder.encode(text, Charsets.UTF_8).replace("+", "%20")
        val scheme = if (proxy.type == ProxyType.SOCKS) "socks5h" else "http"
        val user = proxy.username?.takeIf { it.isNotEmpty() }?.let { "${encode(it)}:${encode(proxy.password.orEmpty())}@" }
        return "$scheme://${user.orEmpty()}${proxy.host}:${proxy.port}"
    }

    /** also used for `.torrent` links; [url] decides the proxy */
    internal fun clientFor(client: OkHttpClient, proxies: ProxyStrategyProvider, url: String = RELEASE_HOST): OkHttpClient {
        val builder = client.newBuilder()
        when (val strategy = proxies.getProxyStrategyFor(url)) {
            ProxyStrategy.Direct -> builder.proxy(java.net.Proxy.NO_PROXY)
            ProxyStrategy.UseSystem -> ProxySelector.getDefault()?.let { builder.proxySelector(it) }
            is ProxyStrategy.ManualProxy -> {
                val proxy = strategy.proxy
                val type = if (proxy.type == ProxyType.SOCKS) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
                builder.proxy(java.net.Proxy(type, InetSocketAddress(proxy.host, proxy.port)))
                proxy.username?.takeIf { it.isNotEmpty() && type == java.net.Proxy.Type.HTTP }?.let { user ->
                    builder.proxyAuthenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) null
                        else response.request.newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(user, proxy.password.orEmpty())).build()
                    }
                }
            }

            is ProxyStrategy.ByScript -> pacNotSupported()
        }
        return builder.build()
    }
}
