package ir.amirab.downloader.downloaditem.dash

import ir.amirab.downloader.downloaditem.hls.BadHLSResponseException
import ir.amirab.downloader.downloaditem.hls.HLSAudio
import ir.amirab.downloader.downloaditem.hls.HLSDrmProtectedException
import ir.amirab.downloader.downloaditem.hls.HLSMaster
import ir.amirab.downloader.downloaditem.hls.HLSPlaylistLoader
import ir.amirab.downloader.downloaditem.hls.HLSVariant
import ir.amirab.downloader.exception.DownloadValidationException
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.ceil

/** MyIDM: a stream that is valid, but of a kind we can't download */
class DashNotSupportedException(what: String) : DownloadValidationException(
    "This DASH stream can't be downloaded: $what"
) {
    override fun isCritical() = true
}

/** one request: a whole file, or [rangeLength] bytes of it from [rangeStart]; [duration] in seconds (0 = init section) */
data class DashSegment(
    val link: String,
    val duration: Double,
    val rangeStart: Long? = null,
    val rangeLength: Long? = null,
)

/**
 * one quality of the video or audio. Its segments are listed in [segments]; when [singleFile] is true the last one is a
 * complete media file that still has to be split into ranges.
 */
class DashRepresentation(
    val key: String,
    val isVideo: Boolean,
    val bandwidth: Long,
    val width: Int?,
    val height: Int?,
    val frameRate: Double?,
    val codecs: String,
    val language: String?,
    val role: String?,
    val isProtected: Boolean,
    val timeOffset: Double,
    val singleFile: Boolean,
    private val createSegments: () -> List<DashSegment>,
) {
    val segments: List<DashSegment> by lazy(createSegments)
    val hasOwnAudio get() = isVideo && codecs.split(',').any { codec -> AUDIO_CODECS.any { codec.trim().startsWith(it) } }

    val codecName: String?
        get() {
            val names = if (isVideo) VIDEO_NAMES else AUDIO_NAMES
            return names.entries.firstOrNull { (prefix, _) -> codecs.trim().startsWith(prefix, ignoreCase = true) }?.value
        }

    companion object {
        private val AUDIO_CODECS = listOf("mp4a", "ac-3", "ec-3", "opus", "vorbis", "flac")
        private val VIDEO_NAMES = mapOf(
            "avc" to "H.264", "hvc1" to "H.265", "hev1" to "H.265", "av01" to "AV1", "vp09" to "VP9", "vp9" to "VP9",
            "vp8" to "VP8", "dvh" to "Dolby Vision",
        )
        private val AUDIO_NAMES = mapOf(
            "mp4a" to "AAC", "ac-3" to "AC-3", "ec-3" to "E-AC-3", "opus" to "Opus", "vorbis" to "Vorbis", "flac" to "FLAC",
        )
    }
}

/**
 * MyIDM: a static single-period MPEG-DASH manifest (ISO/IEC 23009-1): SegmentTemplate (number, time, timeline),
 * SegmentList and SegmentBase / plain files.
 */
class DashManifest(
    private val videos: List<DashRepresentation>,
    private val audios: List<DashRepresentation>,
) {
    /** best first; an audio-only manifest offers its audio as the main track */
    private val main = videos.ifEmpty { audios }
        .sortedWith(compareByDescending<DashRepresentation> { it.height ?: 0 }.thenByDescending { it.bandwidth })
    private val separateAudios = if (videos.isEmpty()) emptyList() else audios

    val master = HLSMaster(
        variants = main.map {
            HLSVariant(
                link = it.key,
                bandwidth = it.bandwidth,
                width = it.width,
                height = it.height,
                frameRate = it.frameRate,
                audioGroup = AUDIO_GROUP.takeIf { _ -> needsAudio(it) },
                codec = it.codecName,
            )
        },
        audios = sortAudios(separateAudios).mapIndexed { index, it ->
            HLSAudio(
                link = it.key,
                groupId = AUDIO_GROUP,
                name = listOfNotNull(it.codecName, "${it.bandwidth / 1000} kbps", it.role?.takeIf { r -> r != "main" })
                    .joinToString(" · "),
                language = it.language,
                isDefault = index == 0,
            )
        },
    )

    private fun needsAudio(video: DashRepresentation) = separateAudios.isNotEmpty() && !video.hasOwnAudio

    private fun sortAudios(list: List<DashRepresentation>): List<DashRepresentation> {
        val mainLanguage = (list.firstOrNull { it.role == "main" } ?: list.firstOrNull())?.language
        return list.sortedWith(
            compareBy<DashRepresentation> { it.role != null && it.role != "main" }
                .thenBy { it.language != mainLanguage }
                // AAC/Opus play everywhere, Dolby does not
                .thenBy { it.codecName != "AAC" && it.codecName != "Opus" }
                .thenByDescending { it.bandwidth }
        )
    }

    /** the representations to download: the chosen (default: best) video and, when it is separate, its audio */
    fun select(variant: String?, audio: String?): List<DashRepresentation> {
        val selected = master.variantOf(variant)
        val video = main.first { it.key == selected.link }
        val selectedAudio = master.audioOf(selected, audio)?.let { choice -> audios.first { it.key == choice.link } }
        return listOfNotNull(video, selectedAudio)
    }

    companion object {
        private const val AUDIO_GROUP = "dash"
        private val ROOT = Regex("<(?:[\\w-]+:)?MPD[\\s>]")

        fun isDash(text: String) = ROOT.containsMatchIn(text.take(8 * 1024))

        fun parse(url: String, text: String): DashManifest = DashParser(url, text).parse()
    }
}

private class DashParser(private val url: String, private val text: String) {
    fun parse(): DashManifest {
        val root = readXml()
        // "dynamic" without updates is a finished live stream
        if (root.attr("type") == "dynamic" && root.attr("minimumUpdatePeriod") != null) {
            throw DashNotSupportedException("it is a live stream")
        }
        val periods = root.children("Period")
        if (periods.isEmpty()) throw BadHLSResponseException("the DASH manifest has no period")
        if (periods.size > 1) throw DashNotSupportedException("it has several periods (for example inserted ads)")
        val period = periods.single()
        val duration = period.attr("duration")?.let(::parseDuration)
            ?: root.attr("mediaPresentationDuration")?.let {
                parseDuration(it) - (period.attr("start")?.let(::parseDuration) ?: 0.0)
            }
        val base = resolveBase(resolveBase(url, root), period)
        val all = period.children("AdaptationSet")
            .filterNot { isTrickMode(it) }
            .flatMapIndexed { index, set -> representations(period, set, index, base, duration) }
        if (all.isEmpty()) throw BadHLSResponseException("the DASH manifest has no video or audio")
        val (videos, audios) = all.partition { it.isVideo }
        // a protected quality is skipped only when the same kind of track is also there without protection
        fun clear(list: List<DashRepresentation>) = list.filter { !it.isProtected }.also {
            if (it.isEmpty() && list.isNotEmpty()) throw HLSDrmProtectedException("DASH ContentProtection")
        }
        return DashManifest(clear(videos), clear(audios))
    }

    private fun readXml(): Element {
        // no DTDs: entities could read local files or blow up the memory
        if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) {
            throw BadHLSResponseException("the DASH manifest contains a DTD")
        }
        return try {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .apply { setErrorHandler(null) }
                .parse(InputSource(StringReader(text)))
                .documentElement
        } catch (e: Exception) {
            throw BadHLSResponseException("can't parse the DASH manifest", e)
        }
    }

    private fun isTrickMode(set: Element) = (set.children("EssentialProperty") + set.children("SupplementalProperty"))
        .any { it.attr("schemeIdUri").orEmpty().contains("trickmode", ignoreCase = true) }

    private fun representations(
        period: Element,
        set: Element,
        setIndex: Int,
        periodBase: String,
        duration: Double?,
    ): List<DashRepresentation> {
        val setBase = resolveBase(periodBase, set)
        return set.children("Representation").mapIndexedNotNull { index, representation ->
            fun attr(name: String) = representation.attr(name) ?: set.attr(name)
            val mime = attr("mimeType").orEmpty().lowercase()
            val codecs = attr("codecs").orEmpty()
            val type = set.attr("contentType")?.lowercase() ?: mime.substringBefore('/')
            val isVideo = type == "video" || (type != "audio" && mime.startsWith("video/"))
            val isAudio = type == "audio" || mime.startsWith("audio/")
            if (!isVideo && !isAudio) return@mapIndexedNotNull null // subtitles, thumbnails
            if ((representation.children("EssentialProperty")).any { isTrick(it) }) return@mapIndexedNotNull null
            val id = representation.attr("id")
            val base = resolveBase(setBase, representation)
            val levels = listOf(period, set, representation)
            val info = SegmentInfo(levels)
            val bandwidth = representation.attr("bandwidth")?.toLongOrNull() ?: 0L
            DashRepresentation(
                key = "dash:" + (id ?: "$setIndex/$index"),
                isVideo = isVideo,
                bandwidth = bandwidth,
                width = attr("width")?.toIntOrNull(),
                height = attr("height")?.toIntOrNull(),
                frameRate = attr("frameRate")?.let(::parseRate),
                codecs = codecs,
                language = set.attr("lang")?.takeIf { it != "und" },
                role = set.children("Role").firstOrNull()?.attr("value")?.lowercase(),
                isProtected = (set.children("ContentProtection") + representation.children("ContentProtection")).isNotEmpty(),
                timeOffset = info.timeOffset.toDouble() / info.timescale,
                singleFile = info.isSingleFile,
                createSegments = { segments(info, base, id, bandwidth, duration) },
            )
        }
    }

    private fun isTrick(e: Element) = e.attr("schemeIdUri").orEmpty().contains("trickmode", ignoreCase = true)

    /** SegmentTemplate/List/Base can be given on every level, the inner one wins attribute by attribute */
    private inner class SegmentInfo(levels: List<Element>) {
        val templates = levels.mapNotNull { it.child("SegmentTemplate") }.asReversed()
        val lists = levels.mapNotNull { it.child("SegmentList") }.asReversed()
        val bases = levels.mapNotNull { it.child("SegmentBase") }.asReversed()
        val current = templates.ifEmpty { lists.ifEmpty { bases } }
        val isSingleFile get() = templates.isEmpty() && lists.isEmpty()

        fun attr(name: String) = current.firstNotNullOfOrNull { it.attr(name) }
        fun child(name: String) = current.firstNotNullOfOrNull { it.child(name) }
        fun children(name: String) = current.map { it.children(name) }.firstOrNull { it.isNotEmpty() }.orEmpty()

        val timescale = attr("timescale")?.toLongOrNull()?.takeIf { it > 0 } ?: 1L
        val startNumber = attr("startNumber")?.toLongOrNull() ?: 1L
        val timeOffset = attr("presentationTimeOffset")?.toLongOrNull() ?: 0L
    }

    /** start time and duration in timescale units */
    private class Entry(val time: Long, val duration: Long)

    private fun entries(info: SegmentInfo, periodDuration: Double?, known: Int?): List<Entry> {
        val end = periodDuration?.let { info.timeOffset + ceil(it * info.timescale).toLong() }
        val timeline = info.child("SegmentTimeline")
        if (timeline != null) {
            val result = mutableListOf<Entry>()
            var time = 0L
            val rows = timeline.children("S")
            rows.forEachIndexed { index, row ->
                time = row.attr("t")?.toLongOrNull() ?: time
                val duration = row.attr("d")?.toLongOrNull()?.takeIf { it > 0 }
                    ?: throw BadHLSResponseException("invalid SegmentTimeline")
                val repeat = row.attr("r")?.toLongOrNull() ?: 0L
                val count = if (repeat >= 0) repeat + 1 else {
                    // until the next row, or the end of the period
                    val limit = rows.getOrNull(index + 1)?.attr("t")?.toLongOrNull() ?: end
                    ?: throw BadHLSResponseException("SegmentTimeline without an end")
                    (limit - time + duration - 1) / duration
                }
                checkCount(result.size + count)
                repeat(count.toInt()) {
                    result += Entry(time, duration)
                    time += duration
                }
            }
            return result
        }
        val duration = info.attr("duration")?.toLongOrNull()?.takeIf { it > 0 }
        if (duration == null) {
            // a template without numbering describes one file
            val total = periodDuration?.let { (it * info.timescale).toLong() } ?: 0L
            return List(known ?: 1) { Entry(0, if (known == null || known == 0) total else total / known) }
        }
        val endNumber = info.attr("endNumber")?.toLongOrNull()
        val count = known?.toLong()
            ?: endNumber?.let { it - info.startNumber + 1 }
            ?: periodDuration?.let {
                // a tiny rest is rounding of the period duration and not a segment
                ceil(it * info.timescale / duration - 0.001).toLong()
            }
            ?: throw DashNotSupportedException("its length is unknown")
        checkCount(count)
        return List(count.toInt()) { Entry(it * duration, duration) }
    }

    private fun checkCount(count: Long) {
        if (count !in 0..MAX_SEGMENTS) throw BadHLSResponseException("the DASH manifest lists $count segments")
    }

    private fun segments(
        info: SegmentInfo, base: String, id: String?, bandwidth: Long, periodDuration: Double?,
    ): List<DashSegment> {
        fun seconds(units: Long) = units.toDouble() / info.timescale
        val result = mutableListOf<DashSegment>()
        val init = info.child("Initialization")
        when {
            info.templates.isNotEmpty() -> {
                fun fill(template: String, number: Long, time: Long) =
                    HLSPlaylistLoader.resolve(base, fillTemplate(template, id.orEmpty(), bandwidth, number, time))
                info.attr("initialization")?.let { result += DashSegment(fill(it, 0, 0), 0.0) }
                    ?: init?.let { result += initialization(it, base) }
                val media = info.attr("media") ?: throw BadHLSResponseException("SegmentTemplate without media")
                val entries = entries(info, periodDuration, null).let {
                    if (media.contains("\$Number") || media.contains("\$Time")) it else it.take(1)
                }
                entries.forEachIndexed { index, entry ->
                    result += DashSegment(fill(media, info.startNumber + index, entry.time), seconds(entry.duration))
                }
            }

            info.lists.isNotEmpty() -> {
                init?.let { result += initialization(it, base) }
                val urls = info.children("SegmentURL")
                val entries = entries(info, periodDuration, urls.size)
                urls.forEachIndexed { index, segment ->
                    val range = segment.attr("mediaRange")?.let(::parseRange)
                    result += DashSegment(
                        link = segment.attr("media")?.let { HLSPlaylistLoader.resolve(base, it) } ?: base,
                        duration = entries.getOrNull(index)?.let { seconds(it.duration) } ?: 0.0,
                        rangeStart = range?.first,
                        rangeLength = range?.second,
                    )
                }
            }

            else -> {
                // the file itself starts with its init section, unless that is stored somewhere else
                init?.takeIf { it.attr("sourceURL") != null }?.let { initialization(it, base) }
                    ?.takeIf { it.link != base }
                    ?.let { result += it }
                result += DashSegment(base, periodDuration ?: 0.0)
            }
        }
        if (result.none { it.duration > 0 } && !info.isSingleFile) {
            throw BadHLSResponseException("the DASH manifest has no segments")
        }
        return result
    }

    private fun initialization(element: Element, base: String): DashSegment {
        val range = element.attr("range")?.let(::parseRange)
        return DashSegment(
            link = element.attr("sourceURL")?.let { HLSPlaylistLoader.resolve(base, it) } ?: base,
            duration = 0.0,
            rangeStart = range?.first,
            rangeLength = range?.second,
        )
    }

    private fun resolveBase(base: String, element: Element): String {
        val own = element.child("BaseURL")?.textContent?.trim()?.takeIf { it.isNotEmpty() } ?: return base
        return HLSPlaylistLoader.resolve(base, own)
    }

    private fun Element.attr(name: String): String? = if (hasAttribute(name)) getAttribute(name).trim() else null

    private fun Element.children(name: String): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
            .filter { (it.localName ?: it.tagName.substringAfter(':')) == name }
    }

    private fun Element.child(name: String) = children(name).firstOrNull()

    companion object {
        private const val MAX_SEGMENTS = 200_000L
        private val DURATION = Regex(
            "P(?:([\\d.]+)Y)?(?:([\\d.]+)M)?(?:([\\d.]+)D)?(?:T(?:([\\d.]+)H)?(?:([\\d.]+)M)?(?:([\\d.]+)S)?)?"
        )
        private val DURATION_UNITS = listOf(365 * 86400.0, 30 * 86400.0, 86400.0, 3600.0, 60.0, 1.0)
        private val VARIABLE = Regex("\\$(RepresentationID|Number|Bandwidth|Time)?(?:%0(\\d{1,2})d)?\\$")

        fun parseDuration(text: String): Double {
            val match = DURATION.matchEntire(text.trim()) ?: throw BadHLSResponseException("invalid duration: $text")
            return match.groupValues.drop(1).zip(DURATION_UNITS).sumOf { (value, unit) ->
                (value.ifEmpty { "0" }.toDoubleOrNull() ?: throw BadHLSResponseException("invalid duration: $text")) * unit
            }
        }

        fun parseRate(text: String): Double? {
            val parts = text.split('/')
            val value = parts[0].toDoubleOrNull() ?: return null
            return value / (parts.getOrNull(1)?.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0)
        }

        /** "first-last" to start and length */
        fun parseRange(text: String): Pair<Long, Long> {
            val start = text.substringBefore('-').trim().toLongOrNull()
            val end = text.substringAfter('-', "").trim().toLongOrNull()
            if (start == null || end == null || end < start) throw BadHLSResponseException("invalid byte range: $text")
            return start to end - start + 1
        }

        fun fillTemplate(template: String, id: String, bandwidth: Long, number: Long, time: Long): String =
            VARIABLE.replace(template) { match ->
                val width = match.groupValues[2].toIntOrNull() ?: 1
                when (match.groupValues[1]) {
                    "RepresentationID" -> id
                    "Number" -> number.toString().padStart(width, '0')
                    "Bandwidth" -> bandwidth.toString().padStart(width, '0')
                    "Time" -> time.toString().padStart(width, '0')
                    else -> "$"
                }
            }
    }
}
