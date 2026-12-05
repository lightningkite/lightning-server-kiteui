package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.core.Signal
import kotlin.test.Test
import kotlin.test.assertTrue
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
        assertTrue("Featured" !in snapshot && "Archived At" !in snapshot && "Stage Before" !in snapshot, "nothing else has anything to say:\n$snapshot")
    }

    @Test
    fun aBooleanSaysItsNameWhenTrue() = chipsOf(StatusTestRecord(featured = true)) { snapshot ->
        assertTrue("\"Featured\"" in snapshot, snapshot)
    }

    @Test
    fun aNullableSaysItsNameWhenSetAndANullableEnumItsValue() =
        chipsOf(StatusTestRecord(archivedAt = Instant.fromEpochSeconds(0), stageBefore = StatusTestStage.Published)) { snapshot ->
            assertTrue("\"Archived At\"" in snapshot, snapshot)
            assertTrue("\"Published\"" in snapshot, snapshot)
        }

    @Test
    fun aHiddenFieldOrAnUnreadableTypeSaysNothing() = chipsOf(StatusTestRecord(flagged = true, title = "Hello", notStatus = true)) { snapshot ->
        assertTrue("Flagged" !in snapshot, "hidden by @AdminHidden:\n$snapshot")
        assertTrue("Hello" !in snapshot && "\"Title\"" !in snapshot, "a String can't be a status:\n$snapshot")
        assertTrue("Not Status" !in snapshot, "only @Status fields:\n$snapshot")
    }
}
