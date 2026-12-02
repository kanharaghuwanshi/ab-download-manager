package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.dash.DashManifest
import ir.amirab.downloader.downloaditem.dash.DashNotSupportedException
import ir.amirab.downloader.downloaditem.hls.BadHLSResponseException
import ir.amirab.downloader.downloaditem.hls.HLSDrmProtectedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DashManifestTest {
    private val url = "https://cdn.example/a/b/manifest.mpd?token=1"

    private fun mpd(
        sets: String,
        attributes: String = "type=\"static\" mediaPresentationDuration=\"PT10S\"",
        beforePeriod: String = "",
    ) = "<?xml version=\"1.0\"?>\n<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" $attributes>$beforePeriod<Period>$sets</Period></MPD>"

    private fun video(inner: String, attributes: String = "", extra: String = "") =
        "<AdaptationSet mimeType=\"video/mp4\" codecs=\"avc1.4d401f\">$extra<Representation id=\"v1\" bandwidth=\"1000\" width=\"640\" height=\"360\" $attributes>$inner</Representation></AdaptationSet>"

    private fun parse(text: String) = DashManifest.parse(url, text)
    private fun segments(text: String) = parse(text).select(null, null).first().segments

    @Test
    fun numberTemplateWithDuration() {
        val s = segments(mpd(video("<SegmentTemplate timescale=\"1000\" duration=\"4000\" startNumber=\"5\" initialization=\"\$RepresentationID\$/i.mp4\" media=\"\$RepresentationID\$/\$Bandwidth\$/\$Number%04d\$.m4s?x=\$\$\"/>")))
        assertEquals(
            listOf("v1/i.mp4", "v1/1000/0005.m4s?x=$", "v1/1000/0006.m4s?x=$", "v1/1000/0007.m4s?x=$").map { "https://cdn.example/a/b/$it" },
            s.map { it.link },
        )
        assertEquals(listOf(0.0, 4.0, 4.0, 4.0), s.map { it.duration })
    }

    @Test
    fun aTinyRestIsNoSegment() {
        val s = segments(
            mpd(video("<SegmentTemplate duration=\"2\" media=\"\$Number\$.m4s\"/>"), "mediaPresentationDuration=\"PT10.0005S\"")
        )
        assertEquals(5, s.size)
    }

    @Test
    fun timelineWithTimesAndRepeats() {
        val s = segments(
            mpd(
                video(
                    "<SegmentTemplate timescale=\"10\" media=\"\$Time\$.m4s\" presentationTimeOffset=\"100\">" +
                            "<SegmentTimeline><S t=\"100\" d=\"20\" r=\"1\"/><S d=\"10\" r=\"-1\"/></SegmentTimeline></SegmentTemplate>"
                )
            )
        )
        // 2 x 2 s, then 1 s segments until the end of the 10 s period
        assertEquals(listOf(100, 120, 140, 150, 160, 170, 180, 190), s.map { it.link.substringAfterLast('/').substringBefore('.').toInt() })
        assertEquals(10.0, s.sumOf { it.duration })
    }

    @Test
    fun openRepeatEndsAtTheNextRow() {
        val s = segments(
            mpd(
                video(
                    "<SegmentTemplate media=\"\$Time\$.m4s\"><SegmentTimeline><S t=\"0\" d=\"2\" r=\"-1\"/><S t=\"8\" d=\"2\"/></SegmentTimeline></SegmentTemplate>"
                )
            )
        )
        assertEquals(listOf("0.m4s", "2.m4s", "4.m4s", "6.m4s", "8.m4s"), s.map { it.link.substringAfterLast('/') })
    }

    @Test
    fun templateAttributesAreInheritedAndOverridden() {
        val s = segments(
            mpd(
                "<SegmentTemplate timescale=\"1\" duration=\"5\" media=\"outer-\$Number\$.m4s\" initialization=\"init.mp4\"/>" +
                        video("<SegmentTemplate media=\"inner-\$Number\$.m4s\"/>")
            )
        )
        assertEquals(listOf("init.mp4", "inner-1.m4s", "inner-2.m4s"), s.map { it.link.substringAfterLast('/') })
    }

    @Test
    fun baseUrlsOfAllLevelsAreCombined() {
        val s = segments(
            mpd(
                "<BaseURL>period/</BaseURL>" + video("<BaseURL>rep/</BaseURL><SegmentTemplate duration=\"10\" media=\"\$Number\$.m4s\"/>"),
                beforePeriod = "<BaseURL>https://other.example/root/</BaseURL>",
            )
        )
        assertEquals(listOf("https://other.example/root/period/rep/1.m4s"), s.map { it.link })
    }

    @Test
    fun segmentListWithRanges() {
        val s = segments(
            mpd(
                video(
                    "<BaseURL>one.mp4</BaseURL><SegmentList duration=\"5\"><Initialization range=\"0-99\"/>" +
                            "<SegmentURL mediaRange=\"100-199\"/><SegmentURL mediaRange=\"200-450\"/></SegmentList>"
                )
            )
        )
        assertEquals(listOf(0L to 100L, 100L to 100L, 200L to 251L), s.map { it.rangeStart to it.rangeLength })
        assertTrue(s.all { it.link == "https://cdn.example/a/b/one.mp4" })
    }

    @Test
    fun segmentBaseIsOneFile() {
        val r = parse(
            mpd(video("<BaseURL>one.mp4</BaseURL><SegmentBase indexRange=\"100-200\"><Initialization range=\"0-99\"/></SegmentBase>"))
        ).select(null, null).single()
        assertTrue(r.singleFile)
        assertEquals("https://cdn.example/a/b/one.mp4", r.segments.single().link)
        assertNull(r.segments.single().rangeStart)
    }

    @Test
    fun choicesOfVideoAndAudio() {
        val t = "<SegmentTemplate duration=\"5\" media=\"\$RepresentationID\$-\$Number\$.m4s\"/>"
        val manifest = parse(
            mpd(
                "<AdaptationSet contentType=\"video\" frameRate=\"30000/1001\">$t" +
                        "<Representation id=\"low\" mimeType=\"video/mp4\" codecs=\"avc1\" bandwidth=\"500\" height=\"240\"/>" +
                        "<Representation id=\"high\" mimeType=\"video/mp4\" codecs=\"avc1\" bandwidth=\"5000\" height=\"1080\"/></AdaptationSet>" +
                        "<AdaptationSet contentType=\"video\"><EssentialProperty schemeIdUri=\"http://dashif.org/guidelines/trickmode\" value=\"1\"/>$t" +
                        "<Representation id=\"trick\" mimeType=\"video/mp4\" bandwidth=\"9\" height=\"2160\"/></AdaptationSet>" +
                        "<AdaptationSet contentType=\"audio\" lang=\"en\"><Role schemeIdUri=\"urn:mpeg:dash:role:2011\" value=\"commentary\"/>$t" +
                        "<Representation id=\"comment\" mimeType=\"audio/mp4\" codecs=\"mp4a.40.2\" bandwidth=\"900000\"/></AdaptationSet>" +
                        "<AdaptationSet contentType=\"audio\" lang=\"en\"><Role schemeIdUri=\"urn:mpeg:dash:role:2011\" value=\"main\"/>$t" +
                        "<Representation id=\"dolby\" mimeType=\"audio/mp4\" codecs=\"ec-3\" bandwidth=\"640000\"/>" +
                        "<Representation id=\"a64\" mimeType=\"audio/mp4\" codecs=\"mp4a.40.2\" bandwidth=\"64000\"/>" +
                        "<Representation id=\"a128\" mimeType=\"audio/mp4\" codecs=\"mp4a.40.2\" bandwidth=\"128000\"/></AdaptationSet>" +
                        "<AdaptationSet contentType=\"text\" mimeType=\"text/vtt\"><Representation id=\"sub\" bandwidth=\"1\"><BaseURL>s.vtt</BaseURL></Representation></AdaptationSet>" +
                        "<AdaptationSet mimeType=\"image/jpeg\"><Representation id=\"thumbs\" bandwidth=\"1\"/></AdaptationSet>"
            )
        )
        assertEquals(listOf("dash:high", "dash:low"), manifest.master.variants.map { it.link })
        assertEquals(29.97, manifest.master.variants.first().frameRate!!, 0.01)
        assertEquals("dash:a128", manifest.master.audios.first().link)
        assertEquals(setOf("dash:a128", "dash:a64", "dash:dolby", "dash:comment"), manifest.master.audios.map { it.link }.toSet())
        assertEquals(listOf("dash:high", "dash:a128"), manifest.select(null, null).map { it.key })
        assertEquals(listOf("dash:low", "dash:comment"), manifest.select("dash:low", "dash:comment").map { it.key })
    }

    @Test
    fun videoWithAudioInsideNeedsNoOtherAudio() {
        val t = "<SegmentTemplate duration=\"5\" media=\"\$Number\$.m4s\"/>"
        val manifest = parse(
            mpd(
                "<AdaptationSet mimeType=\"video/mp4\">$t<Representation id=\"mux\" codecs=\"avc1.4d401f, mp4a.40.2\" bandwidth=\"1\"/></AdaptationSet>" +
                        "<AdaptationSet mimeType=\"audio/mp4\">$t<Representation id=\"a\" codecs=\"mp4a.40.2\" bandwidth=\"1\"/></AdaptationSet>"
            )
        )
        assertEquals(listOf("dash:mux"), manifest.select(null, null).map { it.key })
    }

    @Test
    fun audioOnly() {
        val manifest = parse(
            mpd("<AdaptationSet mimeType=\"audio/mp4\"><SegmentTemplate duration=\"5\" media=\"\$Number\$.m4s\"/><Representation id=\"a\" codecs=\"mp4a.40.2\" bandwidth=\"1\"/></AdaptationSet>")
        )
        assertEquals(listOf("dash:a"), manifest.select(null, null).map { it.key })
    }

    @Test
    fun drmIsReported() {
        val t = "<SegmentTemplate duration=\"5\" media=\"\$Number\$.m4s\"/>"
        val protection = "<ContentProtection schemeIdUri=\"urn:mpeg:dash:mp4protection:2011\" value=\"cenc\"/>"
        assertFailsWith<HLSDrmProtectedException> { parse(mpd(video(t, extra = protection))) }
        // protected audio with a clear video is not downloaded without sound
        assertFailsWith<HLSDrmProtectedException> {
            parse(mpd(video(t) + "<AdaptationSet mimeType=\"audio/mp4\">$protection$t<Representation id=\"a\" bandwidth=\"1\"/></AdaptationSet>"))
        }
    }

    @Test
    fun unsupportedKindsAreReported() {
        val v = video("<SegmentTemplate duration=\"5\" media=\"\$Number\$.m4s\"/>")
        assertFailsWith<DashNotSupportedException> { parse(mpd(v, "type=\"dynamic\" minimumUpdatePeriod=\"PT2S\"")) }
        assertFailsWith<DashNotSupportedException> { parse(mpd("$v</Period><Period>$v")) }
        assertFailsWith<DashNotSupportedException> { segments(mpd(v, "type=\"static\"")) }
    }

    @Test
    fun hostileOrBrokenManifests() {
        val v = video("<SegmentTemplate duration=\"5\" media=\"\$Number\$.m4s\"/>")
        assertFailsWith<BadHLSResponseException> {
            parse("<!DOCTYPE MPD [<!ENTITY x SYSTEM \"file:///c:/windows/win.ini\">]>" + mpd(v))
        }
        assertFailsWith<BadHLSResponseException> { parse("<MPD ><Period>") }
        assertFailsWith<BadHLSResponseException> {
            segments(mpd(video("<SegmentTemplate timescale=\"1000000\" duration=\"1\" media=\"\$Number\$.m4s\"/>")))
        }
        assertFailsWith<BadHLSResponseException> {
            segments(mpd(video("<SegmentTemplate media=\"\$Time\$\"><SegmentTimeline><S t=\"0\" d=\"1\" r=\"2000000000\"/></SegmentTimeline></SegmentTemplate>")))
        }
        // links to local files are not followed
        assertFailsWith<BadHLSResponseException> {
            segments(mpd(video("<BaseURL>file:///c:/windows/win.ini</BaseURL>")))
        }
    }

    @Test
    fun detection() {
        assertTrue(DashManifest.isDash(mpd("")))
        assertTrue(DashManifest.isDash("<!-- x --><mpd:MPD xmlns:mpd=\"urn:mpeg:dash:schema:mpd:2011\">"))
        assertFalse(DashManifest.isDash("<html>MPD</html>"))
        assertFalse(DashManifest.isDash("#EXTM3U"))
    }
}
