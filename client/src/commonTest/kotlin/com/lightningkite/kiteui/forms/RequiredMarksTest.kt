package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.data.AdminViewOnly
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.fields
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

@Queryable
data class RequiredTestOrder(
    val customer: Uuid,
    val summary: String,
    val note: String = "",
    val code: String? = null,
    val urgent: Boolean,
    val tags: List<String>,
    @AdminViewOnly val number: Int,
)

class RequiredMarksTest {
    private val module = FormModule().apply { defaults() }
    private val order = RequiredTestOrder(Uuid.random(), "", urgent = false, tags = listOf(), number = 1)

    private fun marks(vararg paths: Optic<RequiredTestOrder, *>): Map<String, String> =
        module.markingRequired(paths.map { FormField(it, it.fields.last().displayName, FieldLocation(Signal(order), it), it.ownerSerialName(), emptyList()) })
            .associate { it.leaf.name to it.mark }

    @Test
    fun requiredIsNotNullWithNoDefaultAndNotAYesOrNoOrACollection() {
        val required = RequiredTestOrder.serializer().fields!!.filter { it.isRequired() }.map { it.name }
        assertEquals(listOf("customer", "summary", "number"), required)
    }

    @Test
    fun whenFewAreRequiredTheyAreMarked() {
        assertEquals(
            mapOf("customer" to " *", "summary" to " *", "note" to "", "code" to "", "urgent" to "", "tags" to "", "number" to ""),
            marks(RequiredTestOrder.customer, RequiredTestOrder.summary, RequiredTestOrder.note, RequiredTestOrder.code, RequiredTestOrder.urgent, RequiredTestOrder.tags, RequiredTestOrder.number),
            "a read-only field is neither counted nor marked",
        )
    }

    @Test
    fun whenMostAreRequiredTheOptionalOnesAreMarked() {
        assertEquals(
            mapOf("customer" to "", "summary" to "", "note" to " (optional)"),
            marks(RequiredTestOrder.customer, RequiredTestOrder.summary, RequiredTestOrder.note),
        )
    }

    @Test
    fun whenNoneAreRequiredNothingIsMarked() {
        assertEquals(mapOf("note" to "", "code" to ""), marks(RequiredTestOrder.note, RequiredTestOrder.code))
    }
}
