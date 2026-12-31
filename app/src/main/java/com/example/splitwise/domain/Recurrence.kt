package com.example.splitwise.domain

import java.time.LocalDate

enum class Interval(val label: String) { NONE("Never"), DAILY("Daily"), WEEKLY("Weekly"), MONTHLY("Monthly"), YEARLY("Yearly") }

object Recurrence {
    /** [anchorDay] keeps "the 31st" on the 31st after a short month; 0 uses the current day. */
    fun next(epochDay: Long, interval: Interval, anchorDay: Int = 0): Long {
        val d = LocalDate.ofEpochDay(epochDay)
        fun anchored(m: LocalDate) = m.withDayOfMonth(minOf(if (anchorDay > 0) anchorDay else d.dayOfMonth, m.lengthOfMonth()))
        val n = when (interval) {
            Interval.NONE -> return epochDay
            Interval.DAILY -> d.plusDays(1)
            Interval.WEEKLY -> d.plusWeeks(1)
            Interval.MONTHLY -> anchored(d.plusMonths(1))
            Interval.YEARLY -> anchored(d.plusYears(1))
        }
        return n.toEpochDay()
    }
}
