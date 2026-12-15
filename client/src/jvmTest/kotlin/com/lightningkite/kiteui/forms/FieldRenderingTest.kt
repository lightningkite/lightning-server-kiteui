package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.optics.notNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FieldRenderingTest {
    private val module = FormModule().apply { defaults() }
    private val saved = Signal(FieldsTestRacer(bib = 7, name = "Ann", club = "Striders", address = FieldsTestAddress(city = "Provo")))
    private val racer = saved.validated()

    @Test
    fun handArrangedFieldsKeepTheirOrder() = uiTest(content = {
        with(module) {
            col {
                fieldForm(racer, FieldsTestRacer.club)
                fieldForm(racer, FieldsTestRacer.address.notNull.city, label = "Home city")
                fieldsForm(racer, *(defaultFields(FieldsTestRacer.serializer()) - setOf(FieldsTestRacer.club, FieldsTestRacer.address)).toTypedArray())
            }
        }
    }) {
        val snapshot = snapshot()
        val labels = listOf("Club", "Home city", "Name", "Bib")
        val positions = labels.map { snapshot.indexOf("\"$it\"") }
        assertTrue(positions.none { it < 0 }, "Every label should show:\n$snapshot")
        assertEquals(positions.sorted(), positions, "Labels should show in the arranged order:\n$snapshot")
    }

    @Test
    fun editingAFieldWritesToTheRecord() = uiTest(content = {
        with(module) { fieldForm(racer, FieldsTestRacer.name) }
    }) {
        val input = assertNotNull(findWithAction("Ann", "setValue"), snapshot())
        setValue(input.path, "Bea")
        waitFor(description = "the name to be written back") { saved.value.name == "Bea" }
    }

    @Test
    fun editingANestedFieldWritesToTheRecord() = uiTest(content = {
        with(module) { fieldForm(racer, FieldsTestRacer.address.notNull.city) }
    }) {
        assertTrue(snapshot().contains("\"City\""), snapshot())
        val input = assertNotNull(findWithAction("Provo", "setValue"), snapshot())
        setValue(input.path, "Orem")
        waitFor(description = "the city to be written back") { saved.value.address?.city == "Orem" }
    }

    @Test
    fun aReadOnlyFieldIsAView() = uiTest(content = {
        val readOnly: Reactive<FieldsTestRacer> = saved
        with(module) { fieldView(readOnly, FieldsTestRacer.name) }
    }) {
        assertTrue(snapshot().contains("Ann"), snapshot())
        assertNull(findWithAction("Ann", "setValue"), snapshot())
    }

    @Test
    fun aViewOnlyFieldIsAViewInAnEditor() = uiTest(content = {
        with(module) { fieldForm(racer, FieldsTestRacer.club) }
    }) {
        assertTrue(snapshot().contains("Striders"), snapshot())
        assertNull(findWithAction("Striders", "setValue"), snapshot())
    }

    @Test
    fun aHiddenFieldShowsNothing() = uiTest(content = {
        with(module) { fieldForm(racer, FieldsTestRacer.notes) }
    }) {
        assertTrue(!snapshot().contains("Notes"), snapshot())
    }
}
