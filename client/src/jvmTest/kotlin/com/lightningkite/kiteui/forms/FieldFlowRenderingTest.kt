package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.core.Signal
import kotlin.test.Test
import kotlin.test.assertEquals

class FieldFlowRenderingTest {
    private val module = FormModule().apply { defaults() }

    // The entry's own fields take a line each (its name and bib as their @Group); only its contact's fields flow, in two
    // flows, as the note of no known length and the checkbox each take a line between them.
    @Test
    fun onlyARecordInsideARecordFlows() = uiTest(content = {
        form(module, RowsTestEntry.serializer(), Signal(RowsTestEntry()))
    }) {
        val snapshot = snapshot()
        assertEquals(2, Regex("RowWrapping").findAll(snapshot).count(), snapshot)
    }
}
