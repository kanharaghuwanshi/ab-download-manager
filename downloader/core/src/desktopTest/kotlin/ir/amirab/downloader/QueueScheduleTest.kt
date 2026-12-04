@file:OptIn(ExperimentalTime::class)

package ir.amirab.downloader

import ir.amirab.downloader.queue.QueueSchedule
import ir.amirab.downloader.queue.QueueSchedule.Change
import ir.amirab.downloader.queue.ScheduleTimes
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime

// 2026-12-04 is a Friday
class QueueScheduleTest {
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime(2026, 12, day, hour, minute).toInstant(TimeZone.UTC)

    private fun schedule(
        start: Int?, end: Int?, days: Set<DayOfWeek> = DayOfWeek.entries.toSet(), zone: TimeZone = TimeZone.UTC,
    ) = QueueSchedule(
        ScheduleTimes(days, LocalTime(start ?: 0, 0), LocalTime(end ?: 0, 0), start != null, end != null), zone
    )

    private val friday = setOf(DayOfWeek.FRIDAY)

    @Test
    fun sameDay() {
        val s = schedule(10, 12)
        assertEquals(Change.Start(at(4, 10)), s.changeBetween(at(4, 9, 59), at(4, 10)))
        assertNull(s.changeBetween(at(4, 10), at(4, 11, 59)))
        assertEquals(Change.Stop(at(4, 12)), s.changeBetween(at(4, 11, 59), at(4, 12, 1)))
        assertEquals(at(4, 12), s.nextChange(at(4, 10)))
        assertEquals(at(4, 10), s.windowStart(at(4, 11)))
        assertNull(s.windowStart(at(4, 12)))
        assertNull(s.windowStart(at(4, 9)))
    }

    @Test
    fun overMidnightBelongsToTheDayItStarts() {
        val s = schedule(23, 7, friday)
        assertNull(s.windowStart(at(4, 6)), "Thursday night")
        assertEquals(at(4, 23), s.windowStart(at(5, 6)))
        assertEquals(Change.Stop(at(5, 7)), s.changeBetween(at(4, 23), at(5, 8)))
        assertEquals(at(5, 7), s.nextChange(at(5, 0)))
        assertEquals(at(11, 23), s.nextChange(at(5, 7)))
    }

    @Test
    fun afterSleepOnlyTheLatestCounts() {
        val s = schedule(10, 12)
        assertEquals(Change.Start(at(4, 10)), s.changeBetween(at(3, 20), at(4, 11)))
        assertEquals(Change.Stop(at(4, 12)), s.changeBetween(at(4, 9), at(4, 18)))
        assertEquals(Change.Start(at(9, 10)), s.changeBetween(at(4, 18), at(9, 11)))
        // the clock was set back
        assertNull(s.changeBetween(at(4, 11), at(4, 9)))
    }

    @Test
    fun onlyOneOfTheTimes() {
        assertEquals(Change.Start(at(4, 10)), schedule(10, null, friday).changeBetween(at(1, 0), at(6, 0)))
        assertNull(schedule(10, null).windowStart(at(4, 11)), "without a stop time there is no window")
        assertEquals(Change.Stop(at(4, 7)), schedule(null, 7, friday).changeBetween(at(1, 0), at(6, 0)))
    }

    @Test
    fun theWholeDay() {
        val s = schedule(8, 8)
        assertEquals(Change.Start(at(4, 8)), s.changeBetween(at(4, 7), at(4, 9)))
        assertEquals(at(3, 8), s.windowStart(at(4, 7)))
    }

    @Test
    fun localTime() {
        val s = schedule(10, 12, zone = TimeZone.of("Asia/Kolkata"))
        assertEquals(at(4, 4, 30), s.nextChange(at(4, 4)))
        assertEquals(at(4, 4, 30), s.windowStart(at(4, 5)))
    }
}
