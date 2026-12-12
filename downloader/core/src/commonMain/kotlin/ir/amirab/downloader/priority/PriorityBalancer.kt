package ir.amirab.downloader.priority

/**
 * MyIDM (D-044): decides how many connections the other downloads get while one has priority. They start with
 * [minConnections]. When the priority download doesn't get slower they get more, e.g. because its server is the slow part;
 * when it does, they give them back. Fed with the speed of the priority download once per second.
 */
class PriorityBalancer(
    private val minConnections: Int = 2,
) {
    var connections = minConnections
        private set

    /** the speed the priority download reaches when the others stay out of the way */
    var best = 0L
        private set

    private var skip = SETTLE_SECONDS
    private var sum = 0L
    private var count = 0
    private var holdSeconds = 0

    fun reset() {
        connections = minConnections
        best = 0
        holdSeconds = 0
        startWindow()
    }

    private fun startWindow() {
        skip = SETTLE_SECONDS
        sum = 0
        count = 0
    }

    fun onSecond(prioritySpeed: Long, maxConnections: Int) {
        if (holdSeconds > 0) holdSeconds--
        // new connections need a moment to get up to speed
        if (skip > 0) {
            skip--
            return
        }
        sum += prioritySpeed
        count++
        if (count < WINDOW_SECONDS) return
        val average = sum / count
        startWindow()
        when {
            best == 0L -> best = average
            average >= best * SAME_FROM -> {
                best = maxOf(best, average)
                if (holdSeconds == 0 && connections < maxConnections) connections++
            }
            // the others took something away
            connections > minConnections -> {
                connections = maxOf(minConnections, connections / 2)
                holdSeconds = HOLD_SECONDS
            }
            // slower although the others can't give more: the line or the server changed, get used to it
            else -> best = average
        }
    }

    companion object {
        const val SETTLE_SECONDS = 4
        const val WINDOW_SECONDS = 6
        const val HOLD_SECONDS = 60
        private const val SAME_FROM = 0.95
    }
}
