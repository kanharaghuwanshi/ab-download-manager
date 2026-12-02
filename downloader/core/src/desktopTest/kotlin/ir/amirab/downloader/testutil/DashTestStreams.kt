package ir.amirab.downloader.testutil

import ir.amirab.downloader.testutil.HLSTestStreams.Companion.ffmpeg
import java.io.File

/** DASH streams of the same sources as [HLSTestStreams]: stream copies, so decoded frames must be identical */
class DashTestStreams(private val sources: HLSTestStreams) {
    private fun dir(name: String) = File(sources.root, name).apply { mkdirs() }

    /** two video qualities (representation 0 = low, 1 = high) and audio, in `out.mpd` */
    fun dash(name: String, vararg extra: String): File = dir(name).also {
        ffmpeg(
            "-i", sources.referenceLow.path, "-i", sources.reference.path,
            "-map", "0:v", "-map", "1:v", "-map", "1:a", "-c", "copy",
            "-f", "dash", "-seg_duration", "1", "-adaptation_sets", "id=0,streams=v id=1,streams=a",
            *extra, "out.mpd", workDir = it,
        )
    }

    fun timelineNumber() = dash("dash-timeline")
    fun timelineTime() = dash("dash-time", "-media_seg_name", "c-\$RepresentationID\$-\$Time\$.m4s").also {
        // FFmpeg names the first audio file by its negative start time, but lists it as 0
        File(it, "c-2--1024.m4s").renameTo(File(it, "c-2-0.m4s"))
    }

    fun numberDuration() = dash("dash-number", "-use_timeline", "0")
    fun segmentList() = dash("dash-list", "-single_file", "1")

    /** every quality is one file (SegmentBase); [padding]: size of a trailing box, to get files of several chunks */
    fun segmentBase(padding: Int): File = dir("dash-base").also { dir ->
        fun file(input: File, map: String, name: String) {
            ffmpeg(
                "-i", input.path, "-map", map, "-c", "copy", "-f", "mp4",
                "-movflags", "+frag_keyframe+empty_moov+default_base_moof+global_sidx", File(dir, name).path,
            )
            val size = padding + 8
            val box = byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()) +
                    "free".toByteArray() + ByteArray(padding) { (it * 31).toByte() }
            File(dir, name).appendBytes(box)
        }
        file(sources.reference, "0:v", "v.mp4")
        file(sources.reference, "0:a", "a.mp4")
        File(dir, "out.mpd").writeText(
            """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT6S"><Period>
            <AdaptationSet mimeType="video/mp4" codecs="avc1.42c00b"><Representation id="v" bandwidth="300000" height="120"><BaseURL>v.mp4</BaseURL><SegmentBase indexRange="0-1"/></Representation></AdaptationSet>
            <AdaptationSet mimeType="audio/mp4" codecs="mp4a.40.2"><Representation id="a" bandwidth="69000"><BaseURL>a.mp4</BaseURL><SegmentBase indexRange="0-1"/></Representation></AdaptationSet>
            </Period></MPD>"""
        )
    }

    /** VP9 and Opus, every quality is one file; throws when this FFmpeg has no encoder for them */
    fun webm(): File = dir("dash-webm").also { dir ->
        ffmpeg("-i", sources.reference.path, "-map", "0:v", "-c:v", "libvpx-vp9", "-deadline", "realtime", "-g", "25", File(dir, "v.webm").path)
        ffmpeg("-i", sources.reference.path, "-map", "0:a", "-c:a", "libopus", File(dir, "a.webm").path)
        File(dir, "out.mpd").writeText(
            """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT6S"><Period>
            <AdaptationSet mimeType="video/webm" codecs="vp9"><Representation id="v" bandwidth="300000" height="120"><BaseURL>v.webm</BaseURL></Representation></AdaptationSet>
            <AdaptationSet mimeType="audio/webm" codecs="opus"><Representation id="a" bandwidth="69000"><BaseURL>a.webm</BaseURL></Representation></AdaptationSet>
            </Period></MPD>"""
        )
    }

    /** TS tracks on a timeline that starts at 10 s, the audio [audioDelay] seconds after the video */
    fun delayedAudioHls(audioDelay: Double): File = dir("hls-delay").also { dir ->
        fun track(map: String, offset: Double, name: String) {
            ffmpeg(
                "-i", sources.reference.path, "-map", map, "-c", "copy", "-muxdelay", "0", "-muxpreload", "0",
                "-output_ts_offset", "$offset", File(dir, "$name.ts").path,
            )
            File(dir, "$name.m3u8").writeText("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:7\n#EXTINF:6.0,\n$name.ts\n#EXT-X-ENDLIST\n")
        }
        track("0:v", 10.0, "v")
        track("0:a", 10.0 + audioDelay, "a")
        File(dir, "master.m3u8").writeText(
            "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"x\",DEFAULT=YES,URI=\"a.m3u8\"\n" +
                    "#EXT-X-STREAM-INF:BANDWIDTH=400000,AUDIO=\"a\"\nv.m3u8\n"
        )
    }

    /** media times of video and audio start at different values; presentationTimeOffset brings them together */
    fun timeOffsets(): File = timelineNumber().let { plain ->
        val dir = dir("dash-offset")
        plain.copyRecursively(dir, overwrite = true)
        fun shift(stream: Int, seconds: Int, timescale: Int) {
            dir.listFiles()!!.filter { it.name.startsWith("chunk-stream$stream-") }.forEach { shiftDecodeTime(it, seconds.toLong() * timescale) }
        }
        shift(1, 100, 12800)
        shift(2, 40, 44100)
        File(dir, "out.mpd").let { mpd ->
            mpd.writeText(
                mpd.readText()
                    .replace("<SegmentTemplate timescale=\"12800\"", "<SegmentTemplate presentationTimeOffset=\"1280000\" timescale=\"12800\"")
                    .replace("<SegmentTemplate timescale=\"44100\"", "<SegmentTemplate presentationTimeOffset=\"1764000\" timescale=\"44100\"")
            )
        }
        dir
    }

    /** adds [delta] to the 64 bit decode time of every tfdt box */
    private fun shiftDecodeTime(file: File, delta: Long) {
        val data = file.readBytes()
        var found = 0
        for (i in 4 until data.size - 16) {
            if (data[i] == 't'.code.toByte() && String(data, i, 4, Charsets.ISO_8859_1) == "tfdt" && data[i + 4].toInt() == 1) {
                val buffer = java.nio.ByteBuffer.wrap(data)
                buffer.putLong(i + 8, buffer.getLong(i + 8) + delta)
                found++
            }
        }
        check(found > 0) { "no tfdt in $file" }
        file.writeBytes(data)
    }
}
