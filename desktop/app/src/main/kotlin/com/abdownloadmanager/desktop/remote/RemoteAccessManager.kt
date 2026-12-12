package com.abdownloadmanager.desktop.remote

import com.abdownloadmanager.integration.remote.RemoteAccess
import com.abdownloadmanager.integration.remote.RemoteServer
import com.abdownloadmanager.integration.remote.RemoteServerSettings
import com.abdownloadmanager.integration.remote.RemoteServerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlin.time.Duration.Companion.milliseconds

/** MyIDM: starts and stops the phone / LAN server from [RemoteOptions] (D-036). */
class RemoteAccessManager(
    private val scope: CoroutineScope,
    val options: RemoteOptionsStorage,
    private val server: RemoteServer,
) {
    val status: StateFlow<RemoteServerStatus> get() = server.status

    private var booted = false

    fun boot() {
        if (booted) return
        booted = true
        if (options.token.value.isEmpty()) options.token.value = RemoteAccess.newToken()
        combine(options.enabled, options.port, options.token) { enabled, port, token ->
            if (enabled && token.isNotEmpty()) RemoteServerSettings(port = port, token = token) else null
        }
            // typing a port passes through other valid ports: wait until it settles
            .debounce(500.milliseconds)
            .distinctUntilChanged()
            .onEach { server.apply(it) }
            .launchIn(scope)
    }

    /** every paired phone has to scan the new QR code */
    fun renewToken() {
        options.token.value = RemoteAccess.newToken()
    }

    fun addresses(): List<String> = RemoteAccess.lanIpv4Addresses()

    /** the token is in the fragment: browsers never send it to the server or in a Referer */
    fun pairingUrl(address: String, port: Int = options.port.value, token: String = options.token.value) =
        "http://$address:$port/#t=$token"
}
