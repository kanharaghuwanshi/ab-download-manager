package com.abdownloadmanager.desktop.utils

import com.abdownloadmanager.updateapplier.UpdateApplier
import com.abdownloadmanager.updatechecker.UpdateChecker
import com.abdownloadmanager.updatechecker.UpdateInfo
import io.github.z4kn4fein.semver.Version

/**
 * MyIDM: the built-in updater is off (D-037). Upstream's updater would replace our build with upstream AB;
 * new MyIDM versions are installed by hand with our own installer.
 * "Check for update" stays in the menu but is disabled, and nothing is asked from GitHub.
 */
class UpdatesOffChecker(currentVersion: Version) : UpdateChecker(currentVersion) {
    override suspend fun getMyPlatformLatestVersion(): UpdateInfo {
        error("Updates are turned off in MyIDM. Install a new version with its installer.")
    }
}

/** Keeps the cleanup of old update files, but reports updates as not supported. */
class UpdatesOffApplier(private val cleaner: UpdateApplier) : UpdateApplier {
    override fun updateSupported(): Boolean = false
    override suspend fun applyUpdate(updateInfo: UpdateInfo) {
        error("Updates are turned off in MyIDM.")
    }

    override suspend fun cleanup() = cleaner.cleanup()
}
