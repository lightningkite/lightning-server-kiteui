package com.lightningkite.kiteui.forms

import kotlinx.serialization.KSerializer
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A typed ID can declare its reference on the ID class instead of on each field. The reference renderers are chosen
 * for such a value through the type's annotation, so they have to find the reference there in every place, not just
 * in forms.
 */
class ForeignKeyRendererTypeReferenceTest {
    private val module = FormModule().apply {
        registerForeignKey()
        types = listOf(
            TypeInfo(
                FkTestUser.serializer(),
                cache = { error("cache not exercised") },
                page = { null },
                renderToString = { "" },
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private val context = RenderContext(FkTestProfile.ID.serializer() as KSerializer<Any?>)
    @Test
    fun theTypesReferenceSelectsTheEditor() {
        assertEquals(ReferenceRenderer.id, module.editRenderer(context)?.id)
    }

    @Test
    fun viewFindsTheReferenceOnTheType() {
        assertEquals(ReferenceRenderer.id, module.viewRenderer(context)?.id)
    }

    @Test
    fun aLineFindsTheReferenceOnTheType() {
        assertEquals(ReferenceTitleViewRenderer.id, module.viewRenderer(context.copy(place = Place.Line))?.id)
    }
}
