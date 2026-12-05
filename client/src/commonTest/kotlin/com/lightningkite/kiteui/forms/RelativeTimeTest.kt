package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.locale.renderToString
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RelativeTimeTest {
    private val zone = TimeZone.UTC
    private val now = LocalDateTime(2026, 12, 5, 15, 0).toInstant(zone)
    private fun at(date: LocalDate, hour: Int, minute: Int) = LocalDateTime(date, LocalTime(hour, minute)).toInstant(zone)
    private fun ago(instant: kotlin.time.Instant) = relativeTime(instant, now, zone)

    @Test
    fun underAMinuteIsJustNow() {
        assertEquals("just now", ago(now - 59.seconds))
        assertEquals("just now", ago(now + 20.seconds))
    }

    @Test
    fun underAnHourCountsMinutes() {
        assertEquals("1 minute ago", ago(now - 1.minutes))
        assertEquals("3 minutes ago", ago(now - 3.minutes - 10.seconds))
        assertEquals("in 59 minutes", ago(now + 59.minutes + 59.seconds))
    }

    @Test
    fun theSameDayCountsHours() {
        assertEquals("1 hour ago", ago(now - 1.hours))
        assertEquals("in 2 hours", ago(now + 2.hours + 30.minutes))
        assertEquals("15 hours ago", ago(at(LocalDate(2026, 12, 5), 0, 0)))
    }

    @Test
    fun theDayBeforeOrAfterIsYesterdayOrTomorrow() {
        assertEquals("yesterday at ${LocalTime(17, 10).renderToString()}", ago(at(LocalDate(2026, 12, 4), 17, 10)))
        assertEquals("tomorrow at ${LocalTime(9, 0).renderToString()}", ago(at(LocalDate(2026, 12, 6), 9, 0)))
        // Two hours before 1 AM is still yesterday.
        val earlyMorning = at(LocalDate(2026, 12, 5), 1, 0)
        assertEquals("yesterday at ${LocalTime(23, 0).renderToString()}", relativeTime(earlyMorning - 2.hours, earlyMorning, zone))
    }

    @Test
    fun withinAWeekCountsDays() {
        assertEquals("2 days ago", ago(at(LocalDate(2026, 12, 3), 18, 0)))
        assertEquals("in 6 days", ago(now + 6.days))
        assertEquals("7 days ago", ago(now - 7.days))
    }

    @Test
    fun beyondAWeekIsAbsoluteOnly() {
        assertNull(ago(now - 7.days - 1.minutes))
        assertNull(ago(now + 30.days))
    }
}
