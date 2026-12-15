package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Constant
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.notNull
import kotlin.test.Test
import kotlin.test.assertEquals

class FieldVisibilityTest {
    private val module = FormModule()
    private val racer = Constant(FieldsTestRacer())

    private fun visibilityOf(path: AnyOptic<FieldsTestRacer>) = module.visibility(racer, path).state.get()

    @Test
    fun importanceOrderPutsNamesFirst() {
        assertEquals(
            listOf("name", "bib", "club", "address", "_id"),
            module.defaultFields(FieldsTestRacer.serializer()).map { it.name },
        )
    }

    @Test
    fun declaredOrderKeepsTheModelsOrder() {
        module.fieldOrder = FieldOrder.Declared
        assertEquals(
            listOf("_id", "bib", "name", "club", "address"),
            module.defaultFields(FieldsTestRacer.serializer()).map { it.name },
        )
    }

    @Test
    fun copyKeepsTheFieldOrder() {
        module.fieldOrder = FieldOrder.Declared
        assertEquals(FieldOrder.Declared, module.copy().fieldOrder)
    }

    @Test
    fun plainFieldIsEditable() {
        assertEquals(FieldVisibility.EDIT, visibilityOf(FieldsTestRacer.name))
    }

    @Test
    fun hiddenAnnotationHides() {
        assertEquals(FieldVisibility.HIDDEN, visibilityOf(FieldsTestRacer.notes))
    }

    @Test
    fun viewOnlyAnnotationMakesItReadOnly() {
        assertEquals(FieldVisibility.READ, visibilityOf(FieldsTestRacer.club))
    }

    @Test
    fun nestedFieldFollowsItsOwnAnnotations() {
        assertEquals(FieldVisibility.EDIT, visibilityOf(FieldsTestRacer.address.notNull.city))
        assertEquals(FieldVisibility.HIDDEN, visibilityOf(FieldsTestRacer.address.notNull.gateCode))
    }

    @Test
    fun nestedFieldUnderAHiddenParentIsHidden() {
        assertEquals(FieldVisibility.HIDDEN, visibilityOf(FieldsTestRacer.previousAddress.city))
    }

    @Test
    fun visibilitySettingsOverrideTheDefaults() {
        module.visibilitySettings[Annotations.AdminHidden] = FieldVisibility.READ
        assertEquals(FieldVisibility.READ, visibilityOf(FieldsTestRacer.notes))
        assertEquals(FieldVisibility.READ, visibilityOf(FieldsTestRacer.previousAddress.city))
    }
}
