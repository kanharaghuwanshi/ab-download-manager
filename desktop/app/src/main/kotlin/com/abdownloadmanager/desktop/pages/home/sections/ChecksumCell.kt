package com.abdownloadmanager.desktop.pages.home.sections

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.text.style.TextOverflow
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.checksum.ChecksumVerifier
import com.abdownloadmanager.shared.util.checksum.ChecksumVerifyResult
import com.abdownloadmanager.shared.util.checksum.ChecksumVerifyState
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.util.compose.resources.myStringResource
import org.koin.mp.KoinPlatform

// MyIDM: result of the automatic checksum check (empty when the download has no expected checksum)
@Composable
fun ChecksumCell(
    itemState: IDownloadItemState,
) {
    val verifier = remember { KoinPlatform.getKoin().get<ChecksumVerifier>() }
    val states by verifier.states.collectAsState()
    val state = states[itemState.id] ?: return
    val (text, color) = when (state) {
        is ChecksumVerifyState.Verifying -> myStringResource(
            Res.string.checksum_state_verifying,
            Res.string.checksum_state_verifying_createArgs(percent = state.percent.toString()),
        ) to null

        is ChecksumVerifyResult.Matched -> myStringResource(
            Res.string.checksum_state_matched,
            Res.string.checksum_state_matched_createArgs(algorithm = state.algorithm),
        ) to myColors.success

        is ChecksumVerifyResult.Mismatched -> myStringResource(
            Res.string.checksum_state_mismatched,
            Res.string.checksum_state_mismatched_createArgs(algorithm = state.algorithm),
        ) to myColors.error

        is ChecksumVerifyResult.Failed -> myStringResource(
            Res.string.checksum_state_failed,
            Res.string.checksum_state_failed_createArgs(reason = state.reason),
        ) to myColors.warning
    }
    if (color != null) {
        Text(text = text, maxLines = 1, fontSize = myTextSizes.base, overflow = TextOverflow.Ellipsis, color = color)
    } else {
        Text(text = text, maxLines = 1, fontSize = myTextSizes.base, overflow = TextOverflow.Ellipsis)
    }
}
