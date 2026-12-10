package com.abdownloadmanager.shared.pages.adddownload

import kotlinx.serialization.Serializable

@Serializable
data class SilentImportOptions(
    val silentDownload: Boolean,
)

@Serializable
data class ImportOptions(
    val silentImport: SilentImportOptions? = null,
    // MyIDM: came from a download button on a page item; the window offers to skip itself next time (D-040)
    val fromPageButton: Boolean = false,
)
