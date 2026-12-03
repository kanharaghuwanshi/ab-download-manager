package com.abdownloadmanager.shared.downloaderinui.ytdlp

import androidx.compose.runtime.mutableStateListOf
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpFormat
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpInfo
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpQuality
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn

/** MyIDM: quality or audio only. The qualities are known after yt-dlp has answered, the list is filled then. */
class YtDlpFormatConfigurable(
    responseInfo: StateFlow<YtDlpInfo?>,
    credentials: MutableStateFlow<YtDlpCredentials>,
    scope: CoroutineScope,
) {
    private val values = mutableStateListOf<String?>()

    @Volatile
    private var qualities: List<YtDlpQuality> = emptyList()

    val configurable = EnumConfigurable(
        title = Res.string.hls_quality.asStringSource(),
        description = Res.string.ytdlp_quality_description.asStringSource(),
        backedBy = credentials.mapTwoWayStateFlow(
            map = { YtDlpFormat.parse(it.selectedFormat).key },
            unMap = { copy(selectedFormat = it) },
        ),
        possibleValues = values,
        itemTitle = ::describe,
    )

    init {
        fill(null)
        combine(responseInfo, credentials) { info, current ->
            // the answer is cleared while the link is checked again, the choices stay
            if (info != null) qualities = info.qualities
            fill(current.selectedFormat)
        }.launchIn(scope)
    }

    private fun fill(selected: String?) {
        val keys = listOf(null) + qualities.map { YtDlpFormat.Video(it.height).key } +
                YtDlpFormat.audioExtensions.map { YtDlpFormat.Audio(it).key }
        val all = (keys + YtDlpFormat.parse(selected).key).distinct()
        if (values.toList() != all) {
            values.clear()
            values.addAll(all)
        }
    }

    private fun describe(key: String?): StringSource = when (val format = YtDlpFormat.parse(key)) {
        YtDlpFormat.Best -> Res.string.hls_quality_best.asStringSource()
        is YtDlpFormat.Audio -> "${Res.string.ytdlp_audio_only.asStringSource().getString()} · ${format.extension.uppercase()}".asStringSource()
        is YtDlpFormat.Video -> {
            val quality = qualities.find { it.height == format.height }
            listOfNotNull(
                "${quality?.label ?: format.height}p",
                quality?.fps?.takeIf { it > 30.5 }?.let { "${Math.round(it)} fps" },
            ).joinToString(" · ").asStringSource()
        }
    }
}
