package com.abdownloadmanager.shared.downloaderinui.hls.add

import androidx.compose.runtime.mutableStateListOf
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import ir.amirab.downloader.downloaditem.hls.HLSAudio
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.hls.HLSMaster
import ir.amirab.downloader.downloaditem.hls.HLSResponseInfo
import ir.amirab.downloader.downloaditem.hls.HLSVariant
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn

/**
 * MyIDM: quality and audio choice for a HLS master playlist or DASH manifest. Both are hidden when there is nothing to choose.
 * The possible values are only known after the playlist was loaded, so they are snapshot lists filled later.
 */
class HLSQualityConfigurables(
    responseInfo: StateFlow<HLSResponseInfo?>,
    credentials: MutableStateFlow<HLSDownloadCredentials>,
    scope: CoroutineScope,
) {
    private val qualities = mutableStateListOf<String?>(null)
    private val audios = mutableStateListOf<String?>(null)
    private val qualityVisible = MutableStateFlow(false)
    private val audioVisible = MutableStateFlow(false)

    // the response is cleared while a new choice is being loaded, the choices stay
    @Volatile
    private var master: HLSMaster? = null
    private var masterLink: String? = null

    val list: List<Configurable<*>> = listOf(
        EnumConfigurable(
            title = Res.string.hls_quality.asStringSource(),
            description = Res.string.hls_quality_description.asStringSource(),
            backedBy = credentials.mapTwoWayStateFlow(
                map = { it.selectedVariant },
                unMap = { copy(selectedVariant = it) },
            ),
            possibleValues = qualities,
            itemTitle = { link: String? ->
                link?.let { master?.variants?.find { v -> v.link == link } }
                    ?.let(::describe)
                    ?: Res.string.hls_quality_best.asStringSource()
            },
            visible = qualityVisible,
        ),
        EnumConfigurable(
            title = Res.string.hls_audio.asStringSource(),
            description = Res.string.hls_audio_description.asStringSource(),
            backedBy = credentials.mapTwoWayStateFlow(
                map = { it.selectedAudio },
                unMap = { copy(selectedAudio = it) },
            ),
            possibleValues = audios,
            itemTitle = { link: String? ->
                link?.let { master?.audios?.find { a -> a.link == link } }
                    ?.let(::describe)
                    ?: Res.string.hls_audio_default.asStringSource()
            },
            visible = audioVisible,
        ),
    )

    init {
        combine(responseInfo, credentials) { info, current ->
            if (info != null) {
                master = info.master
                masterLink = current.link
            } else if (masterLink != current.link) {
                master = null
            }
            val choices = master
            val links = choices?.variants?.map { it.link }.orEmpty()
            val audioLinks = choices
                ?.let { it.audiosOf(it.variantOf(current.selectedVariant)) }
                ?.mapNotNull { it.link }?.distinct().orEmpty()
            update(qualities, links)
            update(audios, audioLinks)
            qualityVisible.value = links.size > 1
            audioVisible.value = audioLinks.size > 1
        }.launchIn(scope)
    }

    private fun update(target: MutableList<String?>, links: List<String>) {
        val values = listOf(null) + links
        if (target.toList() != values) {
            target.clear()
            target.addAll(values)
        }
    }

    companion object {
        fun describe(variant: HLSVariant): StringSource = listOfNotNull(
            variant.height?.let { "${it}p" },
            variant.frameRate?.takeIf { it > 30.5 }?.let { "${Math.round(it)} fps" },
            "%.1f Mbps".format(variant.bandwidth / 1_000_000.0),
            variant.codec,
        ).joinToString(" · ").asStringSource()

        fun describe(audio: HLSAudio): StringSource =
            listOfNotNull(audio.language?.takeIf { it != audio.name }, audio.name).joinToString(" · ").asStringSource()
    }
}
