package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.part.MediaSegment

/** MyIDM: one track (video with or without audio, or a separate audio) of a HLS or DASH stream */
interface StreamTrack {
    /**
     * what this track is (quality, language), independent of links that may change;
     * already downloaded parts are only kept when it stays the same. null = there was no choice
     */
    val key: String?
    val duration: Double

    /** [trackIndex] 0 is the main track. Part ids of a track start at [firstPartId]. */
    fun plan(trackIndex: Int): List<MediaSegment>

    companion object {
        /** ids of one track; far more than any playlist has */
        private const val TRACK_ID_STEP = 1_000_000_000L

        fun firstPartId(trackIndex: Int) = trackIndex * TRACK_ID_STEP
        fun isFirstPart(part: MediaSegment) = part.segmentIndex % TRACK_ID_STEP == 0L
        fun plan(tracks: List<StreamTrack>): List<MediaSegment> = tracks.flatMapIndexed { index, it -> it.plan(index) }
    }
}
