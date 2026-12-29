package com.airi.assistant.agent.scheduler

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleTimeTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val hour = 3_600_000L

    @Test
    fun laterTodayOrTomorrow() {
        assertEquals(9 * hour, ScheduleTime.nextRunMs("09:00", 8 * hour, utc))
        assertEquals(33 * hour, ScheduleTime.nextRunMs("09:00", 9 * hour, utc))
    }

    @Test
    fun invalidTimeIsRejected() {
        assertNull(ScheduleTime.nextRunMs("25:00", 0, utc))
        assertNull(ScheduleTime.nextRunMs(null, 0, utc))
    }

    @Test
    fun shortMonthUsesItsLastDay() {
        val feb28 = (31 + 27) * 24 * hour
        assertEquals(true, ScheduleTime.isMonthDay(31, feb28, utc))
        assertEquals(false, ScheduleTime.isMonthDay(15, feb28, utc))
    }

    @Test
    fun weeklyKeepsTheChosenWeekdayWhenTodayHasPassed() {
        assertEquals(
            (7 * 24 + 9) * hour,
            ScheduleTime.firstRunMs(0, "09:00", ScheduleRecurrence.WEEKLY, 10 * hour, zone = utc),
        )
    }

    @Test
    fun monthlyKeepsDay31AcrossShortMonths() {
        val jan31 = 30 * 24 * hour
        val feb28 = (31 + 27) * 24 * hour
        val mar31 = (31 + 28 + 30) * 24 * hour
        assertEquals(
            feb28 + 9 * hour,
            ScheduleTime.firstRunMs(jan31, "09:00", ScheduleRecurrence.MONTHLY, jan31 + 10 * hour, zone = utc),
        )
        assertEquals(
            mar31 + 9 * hour,
            ScheduleTime.firstRunMs(feb28, "09:00", ScheduleRecurrence.MONTHLY, feb28 + 10 * hour, 31, utc),
        )
    }
}
