package com.airi.assistant.agent.scheduler

import java.util.Calendar
import java.util.TimeZone

/** The next moment a wall-clock "HH:mm" comes round: today if still ahead, otherwise tomorrow. */
object ScheduleTime {
    private val PATTERN = Regex("([01]?\\d|2[0-3]):([0-5]\\d)")

    fun nextRunMs(timeOfDay: String?, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Long? {
        val match = PATTERN.matchEntire(timeOfDay?.trim().orEmpty()) ?: return null
        val next = Calendar.getInstance(zone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, match.groupValues[1].toInt())
            set(Calendar.MINUTE, match.groupValues[2].toInt())
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (next.timeInMillis <= nowMs) next.add(Calendar.DAY_OF_YEAR, 1)
        return next.timeInMillis
    }

    /**
     * First run on or after the chosen day. A weekly task keeps the chosen weekday and a monthly
     * one keeps [anchorDay], even when today's time has already passed.
     */
    fun firstRunMs(
        dayMs: Long,
        timeOfDay: String?,
        recurrence: ScheduleRecurrence,
        nowMs: Long,
        anchorDay: Int = 0,
        zone: TimeZone = TimeZone.getDefault(),
    ): Long? {
        val match = PATTERN.matchEntire(timeOfDay?.trim().orEmpty()) ?: return null
        val base = Calendar.getInstance(zone).apply {
            timeInMillis = dayMs
            set(Calendar.HOUR_OF_DAY, match.groupValues[1].toInt())
            set(Calendar.MINUTE, match.groupValues[2].toInt())
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (recurrence != ScheduleRecurrence.WEEKLY && recurrence != ScheduleRecurrence.MONTHLY) {
            return if (base.timeInMillis > nowMs) base.timeInMillis else nextRunMs(timeOfDay, nowMs, zone)
        }
        val anchor = if (anchorDay > 0) anchorDay else base.get(Calendar.DAY_OF_MONTH)
        var step = 0
        while (true) {
            val next = (base.clone() as Calendar).apply {
                if (recurrence == ScheduleRecurrence.WEEKLY) {
                    add(Calendar.WEEK_OF_YEAR, step)
                } else {
                    set(Calendar.DAY_OF_MONTH, 1)
                    add(Calendar.MONTH, step)
                    set(Calendar.DAY_OF_MONTH, minOf(anchor, getActualMaximum(Calendar.DAY_OF_MONTH)))
                }
            }
            if (next.timeInMillis > nowMs) return next.timeInMillis
            step++
        }
    }

    /** True on the anchor day, or on the last day of a month too short to hold it. */
    fun isMonthDay(anchorDay: Int, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        val today = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        return today.get(Calendar.DAY_OF_MONTH) == minOf(anchorDay, today.getActualMaximum(Calendar.DAY_OF_MONTH))
    }

    fun dayOfMonth(ms: Long, zone: TimeZone = TimeZone.getDefault()): Int =
        Calendar.getInstance(zone).apply { timeInMillis = ms }.get(Calendar.DAY_OF_MONTH)

    /** The saved first run moved forward to today or later, keeping its weekday or day of month. */
    fun rollForward(anchorMs: Long, recurrence: ScheduleRecurrence, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val field = when (recurrence) {
            ScheduleRecurrence.WEEKLY -> Calendar.WEEK_OF_YEAR
            ScheduleRecurrence.MONTHLY -> Calendar.MONTH
            else -> return maxOf(anchorMs, nowMs)
        }
        var step = 0
        while (true) {
            // Always counted from the anchor, so the 31st is not lost after a short month.
            val next = Calendar.getInstance(zone).apply { timeInMillis = anchorMs; add(field, step) }.timeInMillis
            if (next >= nowMs) return next
            step++
        }
    }
}
