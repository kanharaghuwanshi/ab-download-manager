package com.abdownloadmanager.android.util

import com.abdownloadmanager.updateapplier.UpdateApplier
import com.abdownloadmanager.updatechecker.UpdateChecker
import com.abdownloadmanager.updatechecker.UpdateInfo
import io.github.z4kn4fein.semver.Version

/**
 * MyIDM: the built-in updater is off on Android too (D-037, D-039). Upstream's checker would offer the
 * official AB APK, which has another package name and signature. New MyIDM APKs come from our releases page.
 */
class UpdatesOffChecker(currentVersion: Version) : UpdateChecker(currentVersion) {
    override suspend fun getMyPlatformLatestVersion(): UpdateInfo {
        error("Updates are turned off in MyIDM. Download the new APK from the MyIDM website.")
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
