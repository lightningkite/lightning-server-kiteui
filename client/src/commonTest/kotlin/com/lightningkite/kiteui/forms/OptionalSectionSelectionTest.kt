package com.lightningkite.kiteui.forms

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.uuid.Uuid

class OptionalSectionSelectionTest {
    private val module = FormModule().apply { defaults() }
    private fun selected(serializer: KSerializer<*>) = module.select(RenderContext(serializer))

    @Test
    fun aNullableDataClassIsAnOptionalSection() {
        assertEquals<Renderer<*>>(OptionalSectionRenderer, selected(FieldsTestAddress.serializer().nullable))
        assertEquals<Renderer<*>>(OptionalSectionRenderer, module.select(RenderContext(FieldsTestRacer.address.serializer)))
    }

    @Test
    fun otherNullablesKeepTheCheckbox() {
        for (serializer in listOf(
            String.serializer().nullable,
            Int.serializer().nullable,
            StatusTestStage.serializer().nullable,
            Uuid.serializer().nullable,
            StatusTestCode.serializer().nullable,
            StatusTestRecord.trial.serializer,
        )) assertNotEquals<Renderer<*>>(OptionalSectionRenderer, selected(serializer), serializer.descriptor.serialName)
    }

    @Test
    fun aNonNullDataClassIsPlainFields() {
        assertEquals<Renderer<*>>(DataClassRenderer, selected(FieldsTestAddress.serializer()))
    }

    @Test
    fun rangesHaveTheirOwnRenderers() {
        assertEquals<Renderer<*>>(OngoingLocalDateRangeRenderer, module.select(RenderContext(StatusTestRecord.employed.serializer)))
        assertEquals<Renderer<*>>(ClosedLocalDateRangeRenderer, module.select(RenderContext(StatusTestRecord.season.serializer)))
    }
}
