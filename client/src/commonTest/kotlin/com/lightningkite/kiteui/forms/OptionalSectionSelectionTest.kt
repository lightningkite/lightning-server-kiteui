package com.lightningkite.kiteui.forms

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class OptionalSectionSelectionTest {
    private val module = FormModule().apply { defaults() }
    private fun editor(serializer: KSerializer<*>) = module.editRenderer(RenderContext(serializer))

    @Test
    fun aNullableDataClassIsAnOptionalSection() {
        assertSame<Any?>(OptionalSection, editor(FieldsTestAddress.serializer().nullable))
        assertSame<Any?>(OptionalSection, editor(FieldsTestRacer.address.serializer))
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
        )) assertNotEquals<Any?>(OptionalSection, editor(serializer), serializer.descriptor.serialName)
        assertSame<Any?>(OptionalValue, editor(String.serializer().nullable))
        assertSame<Any?>(Segmented, editor(StatusTestStage.serializer().nullable), "a few short options are buttons, which offer None themselves")
    }

    @Test
    fun aNonNullDataClassIsPlainFields() {
        val address = RenderContext(FieldsTestAddress.serializer())
        val fields = module.editRenderer(address)
        assertTrue(fields is Fields && !fields.developer, fields.toString())
        assertSame<Any?>(fields, module.viewRenderer(address))
        assertSame<Any?>(RecordTitle, module.viewRenderer(address.copy(place = Place.Line)))
    }

    @Test
    fun rangesHaveTheirOwnRenderers() {
        val employed = RenderContext(StatusTestRecord.employed.serializer)
        val season = RenderContext(StatusTestRecord.season.serializer)
        assertSame<Renderer<*>?>(OngoingDateRange, module.editRenderer(employed))
        assertSame<Renderer<*>?>(OngoingDateRange, module.viewRenderer(employed))
        assertSame<Renderer<*>?>(ClosedDateRange, module.editRenderer(season))
        assertSame<Renderer<*>?>(ClosedDateRange, module.viewRenderer(season))
        assertTrue(module.options(season).none { it.id.raw == "fields" } && module.editOptions(season).none { it.id.raw == "fields" })
        val developer = module.copy().apply { offerDeveloperRenderers = true }
        assertTrue(developer.editOptions(season).any { it.id.raw == "fields" }, "fields on a single-value type are for developers")
    }
}
