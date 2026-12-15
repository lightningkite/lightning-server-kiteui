package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.data.ClosedLocalDateRange
import com.lightningkite.services.data.OngoingLocalDateRange
import com.lightningkite.kiteui.locale.renderToString
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DateRangeRenderingTest {
    private val module = FormModule().apply { defaults() }
    private val dec4 = LocalDate(2026, 12, 4)
    private val jan10 = LocalDate(2027, 1, 10)

    @Test
    fun aValidEndIsWritten() {
        val saved = Signal(StatusTestRecord(employed = OngoingLocalDateRange(dec4, dec4)))
        uiTest(content = { with(module) { fieldForm(saved.validated(), StatusTestRecord.employed) } }) {
            val end = findAll("2026-12-04").filter { "setValue" in it.actions }.last()
            setValue(end.path, "2027-01-10")
            waitFor(description = "the end to be written") { saved.value.employed == OngoingLocalDateRange(dec4, jan10) }
        }
    }

    @Test
    fun anEndBeforeTheStartIsAnIssueAndIsNotWritten() {
        val saved = Signal(StatusTestRecord(employed = OngoingLocalDateRange(dec4, jan10)))
        val record = saved.validated()
        lateinit var submitAttempted: Signal<Boolean>
        uiTest(content = {
            col {
                submitAttempted = context.submitAttempted
                with(module) { fieldForm(record, StatusTestRecord.employed) }
            }
        }) {
            setValue(findWithAction("2027-01-10", "setValue")!!.path, "2026-11-01")
            waitFor(description = "the issue to be reported") { record.issues.awaitOnce().isNotEmpty() }
            assertEquals(listOf("Employed: The range ends on 2026-11-01, before it starts on 2026-12-04."), record.issues.awaitOnce().map { it.description }, "the record's issues name the field")
            assertEquals(OngoingLocalDateRange(dec4, jan10), saved.value.employed, "nothing is written")
            assertTrue("2026-11-01" in snapshot(), "the typed date stays:\n${snapshot()}")
            submitAttempted.value = true
            waitForText("The range ends on 2026-11-01, before it starts on 2026-12-04.")
        }
    }

    @Test
    fun noEndDateClearsAndRestoresTheEnd() {
        val saved = Signal(StatusTestRecord(employed = OngoingLocalDateRange(dec4, jan10)))
        uiTest(content = { with(module) { fieldForm(saved.validated(), StatusTestRecord.employed) } }) {
            val checkbox = suspend { snapshot().lines().first { "toggle" in it }.trim().substringBefore(":") }
            toggle(checkbox())
            waitFor(description = "the end to be cleared") { saved.value.employed == OngoingLocalDateRange(dec4, null) }
            toggle(checkbox())
            waitFor(description = "the end to start on the start day") { saved.value.employed == OngoingLocalDateRange(dec4, dec4) }
        }
    }

    @Test
    fun viewsReadAsARange() {
        val saved: Reactive<StatusTestRecord> = Signal(
            StatusTestRecord(employed = OngoingLocalDateRange(dec4), season = ClosedLocalDateRange(dec4, jan10))
        )
        uiTest(content = {
            col {
                with(module) {
                    fieldView(saved, StatusTestRecord.employed)
                    fieldView(saved, StatusTestRecord.season)
                }
            }
        }) {
            waitForText("${dec4.renderToString()} onward")
            waitForText("${dec4.renderToString()} – ${jan10.renderToString()}")
        }
    }
}
