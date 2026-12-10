package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.data.Group
import com.lightningkite.services.data.IntegerRange
import com.lightningkite.services.data.MaxLength
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.database.optics.Optic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@Queryable
data class RowsTestContact(
    @MaxLength(40) val name: String = "",
    @MaxLength(20) val phone: String = "",
    val note: String = "",
    @IntegerRange(0, 120) val age: Int = 0,
    val verified: Boolean = false,
)

@Queryable
data class RowsTestEntry(
    @Group("who") @MaxLength(20) val name: String = "",
    @Group("who") @IntegerRange(0, 9999) val bib: Int = 0,
    @MaxLength(20) val city: String = "",
    val count: Int = 0,
    val notes: String = "",
    val contact: RowsTestContact = RowsTestContact(),
)

class FieldRowsTest {
    private val module = FormModule().apply { defaults() }

    private fun <T> fieldsOf(record: T, paths: List<Optic<T, *>>) =
        paths.map { FormField(it, it.fields.last().displayName, FieldLocation(Signal(record), it), it.ownerSerialName(), emptyList()) }

    private fun <T> List<List<FormField<T>>>.names() = map { row -> row.map { it.leaf.name } }

    @Test
    fun twoUnrelatedFieldsThatEachReportAWidthNeverShareARow() {
        val fields = fieldsOf(RowsTestEntry(), listOf(RowsTestEntry.city, RowsTestEntry.count))
        fields.forEach { assertNotNull(it.width(module), "${it.label} reports a width") }
        assertEquals(listOf(listOf("city"), listOf("count")), groupedRows(module, fields).names())
    }

    @Test
    fun theMembersOfAGroupShareARow() {
        val fields = fieldsOf(RowsTestEntry(), listOf(RowsTestEntry.name, RowsTestEntry.city, RowsTestEntry.bib))
        assertEquals(listOf(listOf("name", "bib"), listOf("city")), groupedRows(module, fields).names())
    }

    @Test
    fun textOfNoKnownLengthAndASectionWantTheWholeWidth() {
        val (count, notes, contact) = fieldsOf(RowsTestEntry(), listOf(RowsTestEntry.count, RowsTestEntry.notes, RowsTestEntry.contact))
        assertNotNull(count.width(module))
        assertNull(notes.width(module))
        assertNull(contact.width(module))
    }
}
