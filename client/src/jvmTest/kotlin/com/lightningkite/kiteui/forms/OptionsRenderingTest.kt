package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.database.Condition
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OptionsRenderingTest {
    private val module = FormModule().apply { defaults() }

    @Test
    fun aSealedClassSwitchesKindAndEditsTheKindsFields() {
        val shape = Signal<PlacesShape>(PlacesShape.Circle(radius = 3))
        uiTest(content = { form(module, shape) }) {
            setValue(assertNotNull(findWithAction("3", "setValue"), snapshot()).path, "4")
            waitFor(description = "the radius to be written back") { shape.value == PlacesShape.Circle(radius = 4) }
            setValue(assertNotNull(findWithAction("Circle", "setValue"), snapshot()).path, "Square")
            waitFor(description = "the shape to become a square") { shape.value == PlacesShape.Square() }
            waitFor(description = "the square's side to be shown") { snapshot().contains("Side") }
        }
    }

    @Test
    fun aConditionOnTextIsFilledInThroughItsWrappedValue() {
        val condition = Signal<Condition<String>>(Condition.Equal("ann"))
        uiTest(content = { form(module, condition) }) {
            assertTrue(snapshot().contains("\"is\""), snapshot())
            setValue(assertNotNull(findWithAction("ann", "setValue"), snapshot()).path, "bea")
            waitFor(description = "the condition to read is bea") { condition.value == Condition.Equal("bea") }
        }
    }
}
