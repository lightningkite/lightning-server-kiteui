package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Constant
import kotlinx.serialization.KSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

/**
 * A typed ID can declare its reference on the ID class instead of on each field. [ForeignKeyRenderer] is selected for
 * such a value through the type's annotation, so it has to find the reference there in every mode, not just in forms.
 */
class ForeignKeyRendererTypeReferenceTest {
    private val module = FormModule().apply {
        registerForeignKey()
        typeInfo = { name ->
            if (name == FkTestUser.serializer().descriptor.serialName) TypeInfo(
                FkTestUser.serializer(),
                cache = { error("cache not exercised") },
                page = { null },
                renderToString = { "" },
            ) else null
        }
    }

    @Suppress("UNCHECKED_CAST")
    private val context = RenderContext(FkTestProfile.ID.serializer() as KSerializer<Any?>)
    private val value = Constant<Any?>(FkTestProfile.ID(Uuid.random()))

    @Test
    fun theTypesReferenceSelectsTheRenderer() {
        assertEquals<Any?>(ForeignKeyRenderer, module.select(context))
    }

    @Test
    fun viewFindsTheReferenceOnTheType() {
        module.view(context, value)
    }

    @Test
    fun cellViewFindsTheReferenceOnTheType() {
        module.cellView(context, value)
    }
}
