package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.data.Cents
import com.lightningkite.services.data.DisplayName
import com.lightningkite.services.data.EmailAddress
import com.lightningkite.services.data.MaxLength
import com.lightningkite.services.data.Multiline
import com.lightningkite.services.data.PhoneNumber
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.database.optics.Optic
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Serializable
enum class WidthsTestTerms { @DisplayName("Due on receipt") DueOnReceipt, @DisplayName("Net 30") Net30 }

@Queryable
data class WidthsTestRecord(
    @MaxLength(30) val name: String = "",
    @MaxLength(60) val street: String = "",
    @MaxLength(61) val line: String = "",
    val note: String = "",
    @Multiline @MaxLength(1000) val story: String = "",
    val on: LocalDate = LocalDate(2026, 12, 31),
    val at: Instant = Instant.fromEpochSeconds(0),
    val time: LocalTime = LocalTime(12, 59),
    val email: EmailAddress? = null,
    val phone: PhoneNumber? = null,
    val code: Uuid = Uuid.random(),
    val price: Cents = Cents(0),
    val count: Int = 0,
    val amount: Double = 0.0,
    val terms: WidthsTestTerms = WidthsTestTerms.Net30,
)

class InputWidthsTest {
    private val module = FormModule().apply { defaults() }

    private fun field(path: Optic<WidthsTestRecord, *>) =
        FormField(path, path.fields.last().displayName, FieldLocation(Signal(WidthsTestRecord()), path), path.ownerSerialName(), emptyList())

    private fun inputRem(path: Optic<WidthsTestRecord, *>): Double? = field(path).width(module)?.let { it.px / 1.rem.px }

    // What a table column of the field asks for: its view's width in a line.
    private fun columnWidth(path: Optic<WidthsTestRecord, *>): Dimension? {
        val cell = field(path).context.notNull().copy(place = Place.Line)
        return module.viewRenderer(cell).width(cell, module)
    }

    private fun assertFits(characters: Int, extraRem: Double, path: Optic<WidthsTestRecord, *>) {
        val width = assertNotNull(inputRem(path), "${path.fields.last().name} has a width")
        val needed = characters * 0.6 + 1.5 + extraRem
        assertTrue(width >= needed, "${path.fields.last().name}: $width rem holds $characters characters and $extraRem rem more ($needed)")
    }

    @Test
    fun aLimitedTextInputHoldsItsLimitUpToSixtyCharacters() {
        assertFits(30, 0.0, WidthsTestRecord.name)
        assertFits(60, 0.0, WidthsTestRecord.street)
        assertTrue(inputRem(WidthsTestRecord.name)!! < inputRem(WidthsTestRecord.street)!!, "a longer limit is wider")
        assertNull(inputRem(WidthsTestRecord.line), "beyond sixty characters it takes the form's width")
        assertNull(inputRem(WidthsTestRecord.note), "text with no limit takes the form's width")
        assertNull(inputRem(WidthsTestRecord.story), "multi-line text takes the form's width, which its editor caps")
    }

    @Test
    fun fixedKindsHoldTheirWidestValue() {
        // The picker's text, its icon and the Today or Now button beside it.
        assertFits("12/31/2026".length, 1.5 + 4.5, WidthsTestRecord.on)
        assertFits("12/31/2026, 12:59 PM".length, 1.5 + 3.5, WidthsTestRecord.at)
        assertFits("12:59 PM".length, 1.5 + 1.5 + 4.5, WidthsTestRecord.time) // its clock icon too, which cut PM off at 12rem
        assertFits("firstname.lastname@example.com".length, 0.0, WidthsTestRecord.email)
        assertFits("+1 (978) 555-0199".length, 0.0, WidthsTestRecord.phone)
        assertFits(36, 3.0, WidthsTestRecord.code)
        assertFits("$ 1,000,000.00".length, 0.0, WidthsTestRecord.price)
        assertFits("2,147,483,647".length, 0.0, WidthsTestRecord.count)
        assertFits("1,234,567.89".length, 0.0, WidthsTestRecord.amount)
    }

    @Test
    fun anEnumSelectIsAsWideAsItsLongestLabel() {
        assertFits("Due on receipt".length, 1.5, WidthsTestRecord.terms)
        assertTrue(inputRem(WidthsTestRecord.terms)!! < 15.0, "narrower than a fixed 15rem for short labels")
    }

    @Test
    fun tableColumnsKeepTheirWidths() {
        assertEquals(8.rem, columnWidth(WidthsTestRecord.name), "a quarter of the limit")
        assertEquals(null, columnWidth(WidthsTestRecord.note))
        assertEquals(11.rem, columnWidth(WidthsTestRecord.on))
        assertEquals(17.rem, columnWidth(WidthsTestRecord.at))
        assertEquals(6.rem, columnWidth(WidthsTestRecord.time))
        assertEquals(20.rem, columnWidth(WidthsTestRecord.email))
        assertEquals(20.rem, columnWidth(WidthsTestRecord.phone))
        assertEquals(24.rem, columnWidth(WidthsTestRecord.code))
        assertEquals(8.rem, columnWidth(WidthsTestRecord.price))
        assertEquals(15.rem, columnWidth(WidthsTestRecord.terms))
    }
}
