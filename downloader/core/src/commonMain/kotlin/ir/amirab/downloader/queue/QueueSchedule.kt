@file:OptIn(ExperimentalTime::class)

package ir.amirab.downloader.queue

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * MyIDM: the start and stop times of [times] as points in time. A schedule over midnight (23:00 - 07:00) belongs to the day
 * it starts on, its stop time is on the next day.
 */
class QueueSchedule(
    private val times: ScheduleTimes,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    sealed interface Change {
        val at: Instant

        data class Start(override val at: Instant) : Change
        data class Stop(override val at: Instant) : Change
    }

    private val overMidnight = times.enabledStartTime && times.enabledEndTime && times.endTime <= times.startTime

    private fun startOn(day: LocalDate) = LocalDateTime(day, times.startTime).toInstant(zone)
    private fun endOn(day: LocalDate) =
        LocalDateTime(if (overMidnight) day.plus(1, DateTimeUnit.DAY) else day, times.endTime).toInstant(zone)

    private fun days(from: Instant, to: Instant): Sequence<LocalDate> {
        val last = to.toLocalDateTime(zone).date
        return generateSequence(from.toLocalDateTime(zone).date.plus(-1, DateTimeUnit.DAY)) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= last }
            .filter { it.dayOfWeek in times.daysOfWeek }
    }

    private fun changes(from: Instant, to: Instant): List<Change> = days(from, to).flatMap { day ->
        listOfNotNull(
            if (times.enabledStartTime) Change.Start(startOn(day)) else null,
            if (times.enabledEndTime) Change.Stop(endOn(day)) else null,
        )
    }.filter { it.at > from && it.at <= to }.toList()

    /** what has to be done now when nothing was done since [last]: only the latest one counts, the PC may have slept */
    fun changeBetween(last: Instant, now: Instant): Change? =
        // a stop and a start at the same moment: go on
        changes(last, now).sortedWith(compareBy({ it.at }, { it is Change.Start })).lastOrNull()

    fun nextChange(now: Instant): Instant? =
        changes(now, now.plus(9, DateTimeUnit.DAY, zone)).minOfOrNull { it.at }

    /** start of the time window [now] is in; null outside, or when the schedule has no start or no stop time */
    fun windowStart(now: Instant): Instant? {
        if (!times.enabledStartTime || !times.enabledEndTime) return null
        return days(now, now).filter { startOn(it) <= now && now < endOn(it) }.map { startOn(it) }.lastOrNull()
    }
}

val ScheduleTimes.isEnabled get() = enabledStartTime || enabledEndTime
