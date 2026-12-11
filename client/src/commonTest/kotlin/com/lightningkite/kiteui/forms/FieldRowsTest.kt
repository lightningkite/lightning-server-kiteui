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

@Queryable
data class RowsTestPrefixes(
    val mailingStreet: String = "",
    val mailingInstructions: String = "",
    @MaxLength(40) val mailingCity: String = "",
    @MaxLength(10) val mailingZip: String = "",
    @Group("note") val mailingNote: String = "",
    @Group("note") val postNote: String = "",
    val createdAt: Long = 0,
    @MaxLength(40) val createdBy: String = "",
    val name: String = "",
    val nameless: String = "",
    val nameTag: String = "",
    val isActive: Boolean = false,
    val isAdmin: Boolean = false,
    val hasPhoto: Boolean = false,
    val hasBadge: Boolean = false,
)

class FieldRowsTest {
    private val module = FormModule().apply { defaults() }

    private fun <T> fieldsOf(record: T, paths: List<Optic<T, *>>) =
        paths.map { FormField(it, it.fields.last().displayName, FieldLocation(Signal(record), it), it.ownerSerialName(), emptyList()) }

    private fun <T> List<List<FormField<T>>>.names() = map { row -> row.map { it.leaf.name } }

    @Test
    fun twoFieldsWithNoSharedPrefixWordAndNoGroupNeverShareALine() {
        val fields = fieldsOf(RowsTestEntry(), listOf(RowsTestEntry.city, RowsTestEntry.count))
        fields.forEach { assertNotNull(it.width(module), "${it.label} reports a width") }
        assertEquals(listOf(listOf("city"), listOf("count")), groupedRows(module, fields).names())
    }

    @Test
    fun fieldsSideBySideStartingWithTheSameWordShareALine() {
        val fields = fieldsOf(
            RowsTestPrefixes(),
            listOf(RowsTestPrefixes.mailingStreet, RowsTestPrefixes.mailingCity, RowsTestPrefixes.mailingZip, RowsTestPrefixes.createdAt, RowsTestPrefixes.createdBy),
        )
        assertEquals(
            listOf(listOf("mailingStreet", "mailingCity", "mailingZip"), listOf("createdAt", "createdBy")),
            groupedRows(module, fields).names(),
        )
    }

    @Test
    fun aPrefixIsAWholeWordOfANameWithMoreThanOne() {
        val fields = fieldsOf(RowsTestPrefixes(), listOf(RowsTestPrefixes.name, RowsTestPrefixes.nameless, RowsTestPrefixes.nameTag))
        assertEquals(listOf(listOf("name"), listOf("nameless"), listOf("nameTag")), groupedRows(module, fields).names())
    }

    @Test
    fun onlyFieldsSideBySideGroupByPrefixAndTheFormIsNotReordered() {
        val fields = fieldsOf(RowsTestPrefixes(), listOf(RowsTestPrefixes.mailingStreet, RowsTestPrefixes.name, RowsTestPrefixes.mailingCity))
        assertEquals(listOf(listOf("mailingStreet"), listOf("name"), listOf("mailingCity")), groupedRows(module, fields).names())
    }

    @Test
    fun isAndHasAreNotAPrefix() {
        val fields = fieldsOf(RowsTestPrefixes(), listOf(RowsTestPrefixes.isActive, RowsTestPrefixes.isAdmin, RowsTestPrefixes.hasPhoto, RowsTestPrefixes.hasBadge))
        assertEquals(listOf(listOf("isActive"), listOf("isAdmin"), listOf("hasPhoto"), listOf("hasBadge")), groupedRows(module, fields).names())
    }

    @Test
    fun anExplicitGroupWinsOverAPrefix() {
        val fields = fieldsOf(
            RowsTestPrefixes(),
            listOf(RowsTestPrefixes.mailingStreet, RowsTestPrefixes.mailingNote, RowsTestPrefixes.mailingZip, RowsTestPrefixes.postNote),
        )
        assertEquals(listOf(listOf("mailingStreet"), listOf("mailingNote", "postNote"), listOf("mailingZip")), groupedRows(module, fields).names())
    }

    @Test
    fun inANestedRecordFieldsNeedingTheWholeWidthGroupByPrefix() {
        val fields = fieldsOf(
            RowsTestPrefixes(),
            listOf(RowsTestPrefixes.mailingStreet, RowsTestPrefixes.mailingInstructions, RowsTestPrefixes.mailingCity, RowsTestPrefixes.mailingZip),
        )
        assertEquals(
            listOf(listOf("mailingStreet", "mailingInstructions"), listOf("mailingCity", "mailingZip")),
            flowingRows(module, fields).names(),
        )
    }

    @Test
    fun theMembersOfAGroupShareARow() {
        val fields = fieldsOf(RowsTestEntry(), listOf(RowsTestEntry.name, RowsTestEntry.city, RowsTestEntry.bib))
        assertEquals(listOf(listOf("name", "bib"), listOf("city")), groupedRows(module, fields).names())
    }

    @Test
    fun aNestedRecordsFieldsFlowTogetherInOrder() {
        val fields = fieldsOf(RowsTestContact(), listOf(RowsTestContact.name, RowsTestContact.phone, RowsTestContact.age))
        assertEquals(listOf(listOf("name", "phone", "age")), flowingRows(module, fields).names())
    }

    @Test
    fun aFieldNeedingTheWholeWidthBreaksTheFlow() {
        val fields = fieldsOf(
            RowsTestContact(),
            listOf(RowsTestContact.name, RowsTestContact.note, RowsTestContact.phone, RowsTestContact.age, RowsTestContact.verified),
        )
        assertEquals(listOf(listOf("name"), listOf("note"), listOf("phone", "age"), listOf("verified")), flowingRows(module, fields).names())
    }

    @Test
    fun topLevelFieldsThatWouldFlowInANestedRecordStillTakeALineEach() {
        val fields = fieldsOf(RowsTestContact(), listOf(RowsTestContact.name, RowsTestContact.phone, RowsTestContact.age))
        assertEquals(listOf(listOf("name"), listOf("phone"), listOf("age")), groupedRows(module, fields).names())
    }

    @Test
    fun textOfNoKnownLengthAndASectionWantTheWholeWidth() {
        val (count, notes, contact) = fieldsOf(RowsTestEntry(), listOf(RowsTestEntry.count, RowsTestEntry.notes, RowsTestEntry.contact))
        assertNotNull(count.width(module))
        assertNull(notes.width(module))
        assertNull(contact.width(module))
    }
}
