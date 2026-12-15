package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.core.Signal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.lightningkite.services.data.ClosedLocalDateRange
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.Instant

class StatusChipsRenderingTest {
    private val module = FormModule().apply { defaults() }

    private fun chipsOf(record: StatusTestRecord, check: (String) -> Unit) = uiTest(content = {
        with(module) { statusChips(Signal(record), StatusTestRecord.serializer()) }
    }) {
        check(snapshot())
    }

    @Test
    fun anEnumAlwaysSaysItsValue() = chipsOf(StatusTestRecord(stage = StatusTestStage.InReview)) { snapshot ->
        assertTrue("\"In Review\"" in snapshot, snapshot)
        assertTrue("Featured" !in snapshot && "Archived" !in snapshot && "Stage Before" !in snapshot, "nothing else has anything to say:\n$snapshot")
        assertTrue("Active" !in snapshot && "Past" !in snapshot && "Upcoming" !in snapshot, "an unset range says nothing:\n$snapshot")
    }

    @Test
    fun aDateRangesStatusCountsTodayOnBothEnds() {
        val today = LocalDate(2026, 12, 5)
        assertEquals("Upcoming", dateRangeStatus(LocalDate(2026, 12, 6), null, today))
        assertEquals("Active", dateRangeStatus(today, today, today))
        assertEquals("Active", dateRangeStatus(LocalDate(2020, 1, 1), today, today))
        assertEquals("Past", dateRangeStatus(LocalDate(2020, 1, 1), LocalDate(2026, 12, 4), today))
        assertEquals("Active", dateRangeStatus(LocalDate(2020, 1, 1), null, today), "an open end is never past")
    }

    @Test
    fun aDateRangeSaysWhereTodayIsInIt() {
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        chipsOf(StatusTestRecord(contract = ClosedLocalDateRange(today, today))) { snapshot ->
            assertTrue("\"Active\"" in snapshot, snapshot)
        }
        chipsOf(StatusTestRecord(contract = ClosedLocalDateRange(today.plus(1, DateTimeUnit.DAY), today.plus(9, DateTimeUnit.DAY)))) { snapshot ->
            assertTrue("\"Upcoming\"" in snapshot, snapshot)
        }
    }

    @Test
    fun aBooleanSaysItsNameWhenTrue() = chipsOf(StatusTestRecord(featured = true)) { snapshot ->
        assertTrue("\"Featured\"" in snapshot, snapshot)
    }

    @Test
    fun aNullableSaysItsNameWhenSetAndANullableEnumItsValue() =
        chipsOf(StatusTestRecord(archivedAt = Instant.fromEpochSeconds(0), stageBefore = StatusTestStage.Published)) { snapshot ->
            assertTrue("\"Archived\"" in snapshot, "a set timestamp named …At says what happened:\n$snapshot")
            assertTrue("\"Published\"" in snapshot, snapshot)
        }

    @Test
    fun aHiddenFieldOrAnUnreadableTypeSaysNothing() = chipsOf(StatusTestRecord(flagged = true, title = "Hello", notStatus = true)) { snapshot ->
        assertTrue("Flagged" !in snapshot, "hidden by @AdminHidden:\n$snapshot")
        assertTrue("Hello" !in snapshot && "\"Title\"" !in snapshot, "a String can't be a status:\n$snapshot")
        assertTrue("Not Status" !in snapshot, "only @Status fields:\n$snapshot")
    }
}
