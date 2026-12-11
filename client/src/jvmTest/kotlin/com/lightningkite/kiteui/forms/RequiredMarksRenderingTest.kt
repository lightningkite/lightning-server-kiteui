package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.validated
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class RequiredMarksRenderingTest {
    @Test
    fun theRequiredMinorityIsMarkedAfterItsLabel() {
        val order = Signal(RequiredTestOrder(Uuid.random(), "", urgent = false, tags = listOf(), number = 1)).validated()
        val module = FormModule().apply { defaults() }
        uiTest(content = {
            with(module) { fields(order, listOf(RequiredTestOrder.summary, RequiredTestOrder.note, RequiredTestOrder.code, RequiredTestOrder.urgent)) }
        }) {
            waitForText("Summary *")
            val snapshot = snapshot()
            assertTrue("\"Note\"" in snapshot && "Note *" !in snapshot && "(optional)" !in snapshot, snapshot)
        }
    }
}
