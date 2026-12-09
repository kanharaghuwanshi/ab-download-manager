package com.abdownloadmanager.desktop.torrent

import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.shared.util.SharedConstants
import ir.amirab.util.desktop.WindowsRegistry
import ir.amirab.util.platform.Platform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * MyIDM: makes Windows open magnet links and `.torrent` files with this app (current user only, HKCU).
 * The state is read from the registry, it is not a setting of its own: another app may have taken the links since.
 * A choice the user has made in Windows' "Default apps" wins over these keys.
 */
object TorrentLinkHandler {
    private const val CLASSES = "HKEY_CURRENT_USER\\Software\\Classes"
    private const val MAGNET = "$CLASSES\\magnet"
    private const val TORRENT_EXTENSION = "$CLASSES\\.torrent"
    private val TORRENT_TYPE_NAME = "${SharedConstants.appName}.torrent"
    private val TORRENT_TYPE = "$CLASSES\\$TORRENT_TYPE_NAME"

    /** null in a run from source: there is no exe to register */
    private val exe get() = AppInfo.mainExeFile?.takeIf { Platform.getCurrentPlatform() == Platform.Desktop.Windows }

    val isAvailable get() = exe != null

    private fun command(exe: String) = "\"$exe\" \"%1\""

    private val _isRegistered = MutableStateFlow(readState())
    val isRegistered: StateFlow<Boolean> = _isRegistered.asStateFlow()

    private fun readState(): Boolean {
        val exe = exe ?: return false
        return runCatching {
            WindowsRegistry.getValueInRegistry("$MAGNET\\shell\\open\\command", null) == command(exe) &&
                    WindowsRegistry.getValueInRegistry(TORRENT_EXTENSION, null) == TORRENT_TYPE_NAME
        }.getOrDefault(false)
    }

    fun setRegistered(register: Boolean) {
        val exe = exe ?: return
        runCatching {
            if (register) {
                WindowsRegistry.setValueInRegistry(MAGNET, null, "URL:Magnet link")
                WindowsRegistry.setValueInRegistry(MAGNET, "URL Protocol", "")
                WindowsRegistry.setValueInRegistry("$MAGNET\\DefaultIcon", null, "\"$exe\",0")
                WindowsRegistry.setValueInRegistry("$MAGNET\\shell\\open\\command", null, command(exe))
                WindowsRegistry.setValueInRegistry(TORRENT_TYPE, null, "Torrent file")
                WindowsRegistry.setValueInRegistry("$TORRENT_TYPE\\DefaultIcon", null, "\"$exe\",0")
                WindowsRegistry.setValueInRegistry("$TORRENT_TYPE\\shell\\open\\command", null, command(exe))
                WindowsRegistry.setValueInRegistry(TORRENT_EXTENSION, null, TORRENT_TYPE_NAME)
            } else {
                // only what is ours: another app's handler stays
                if (WindowsRegistry.getValueInRegistry("$MAGNET\\shell\\open\\command", null) == command(exe)) {
                    WindowsRegistry.removePathInRegistry("$MAGNET\\shell\\open\\command")
                    WindowsRegistry.removePathInRegistry("$MAGNET\\shell\\open")
                    WindowsRegistry.removePathInRegistry("$MAGNET\\shell")
                    WindowsRegistry.removePathInRegistry("$MAGNET\\DefaultIcon")
                    WindowsRegistry.removePathInRegistry(MAGNET)
                }
                if (WindowsRegistry.getValueInRegistry(TORRENT_EXTENSION, null) == TORRENT_TYPE_NAME) {
                    WindowsRegistry.removeValueInRegistry(TORRENT_EXTENSION, null)
                }
                listOf("\\shell\\open\\command", "\\shell\\open", "\\shell", "\\DefaultIcon", "").forEach {
                    WindowsRegistry.removePathInRegistry(TORRENT_TYPE + it)
                }
            }
        }.onFailure { println("torrent link handler: ${it.message}") }
        _isRegistered.value = readState()
    }
}
