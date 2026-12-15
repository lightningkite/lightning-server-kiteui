package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.EmailAddress
import com.lightningkite.services.data.endInclusive
import com.lightningkite.services.data.start
import com.lightningkite.services.data.Index
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.data.toEmailAddress
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.and
import com.lightningkite.services.database.any
import com.lightningkite.services.database.contains
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.gt
import com.lightningkite.services.database.gte
import com.lightningkite.services.database.inside
import com.lightningkite.services.database.lte
import com.lightningkite.services.database.neq
import com.lightningkite.services.database.not
import com.lightningkite.services.database.optics.Lens
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.optics.raw
import com.lightningkite.services.database.or
import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

@Serializable
enum class FilterTestLevel { Low, High }

@Queryable
data class FilterTestRecord(
    override val _id: Uuid = Uuid.random(),
    val name: String = "",
    val email: EmailAddress = "a@b.com".toEmailAddress(),
    val level: FilterTestLevel = FilterTestLevel.Low,
    val active: Boolean = false,
    @Index val bib: Int = 0,
    val born: LocalDate = LocalDate(2000, 1, 1),
    val tags: List<String> = listOf(),
    val score: Int? = null,
    val address: FieldsTestAddress? = null,
    val home: FieldsTestAddress = FieldsTestAddress(),
) : HasId<Uuid>

/** A bib can't be zero, so a filter on it has no zero default to start from. */
@Serializable
@JvmInline
value class FilterTestBib(val number: Int) {
    init { require(number > 0) { "Bibs start at 1" } }
}

@Queryable
data class FilterTestEntry(
    override val _id: Uuid = Uuid.random(),
    val name: String = "",
    val bib: FilterTestBib = FilterTestBib(1),
) : HasId<Uuid>

@Suppress("UNCHECKED_CAST")
class SimpleConditionTest {
    private val type = FilterTestRecord.serializer() as KSerializer<Any?>

    private fun row(path: Optic<FilterTestRecord, *>, operator: FilterOperator, value: Any?) =
        FilterRow(path as Optic<Any?, Any?>, operator, value)

    private fun Condition<FilterTestRecord>.read() = (this as Condition<Any?>).toFilterRow(type)

    private fun condition(make: (Lens<FilterTestRecord, FilterTestRecord>) -> Condition<FilterTestRecord>) = Condition(make)

    private val everyOperatorOnEveryFamily = listOf(
        row(FilterTestRecord.name, FilterOperator.TextContains, "ann"),
        row(FilterTestRecord.name, FilterOperator.Is, "Ann"),
        row(FilterTestRecord.email, FilterOperator.TextContains, "example"),
        row(FilterTestRecord.email, FilterOperator.Is, "ann@example.com".toEmailAddress()),
        row(FilterTestRecord.level, FilterOperator.Is, FilterTestLevel.High),
        row(FilterTestRecord.level, FilterOperator.IsOneOf, setOf(FilterTestLevel.Low, FilterTestLevel.High)),
        row(FilterTestRecord.active, FilterOperator.Is, true),
        row(FilterTestRecord.active, FilterOperator.IsOneOf, setOf(true)),
        row(FilterTestRecord._id, FilterOperator.Is, Uuid.NIL),
        row(FilterTestRecord._id, FilterOperator.IsOneOf, setOf(Uuid.NIL)),
        row(FilterTestRecord.bib, FilterOperator.AtLeast, 5),
        row(FilterTestRecord.bib, FilterOperator.AtMost, 9),
        row(FilterTestRecord.bib, FilterOperator.Is, 7),
        row(FilterTestRecord.born, FilterOperator.AtLeast, LocalDate(2001, 2, 3)),
        row(FilterTestRecord.born, FilterOperator.AtMost, LocalDate(2001, 2, 3)),
        row(FilterTestRecord.born, FilterOperator.Is, LocalDate(2001, 2, 3)),
        row(FilterTestRecord.tags, FilterOperator.HasItem, "fast"),
        row(FilterTestRecord.score, FilterOperator.AtLeast, 5),
        row(FilterTestRecord.score, FilterOperator.AtMost, 5),
        row(FilterTestRecord.score, FilterOperator.Is, 5),
        row(FilterTestRecord.score, FilterOperator.IsSet, null),
        row(FilterTestRecord.score, FilterOperator.IsNotSet, null),
        row(FilterTestRecord.address, FilterOperator.IsSet, null),
        row(FilterTestRecord.address, FilterOperator.IsNotSet, null),
        row(FilterTestRecord.address.notNull.city, FilterOperator.TextContains, "pro"),
        row(FilterTestRecord.home.city, FilterOperator.Is, "Provo"),
    )

    @Test
    fun everyRowSurvivesARoundTrip() {
        for (original in everyOperatorOnEveryFamily) {
            assertEquals(original, original.toCondition().toFilterRow(type), "${original.path} ${original.operator}")
        }
    }

    @Test
    fun operatorsFollowTheFieldsType() {
        assertEquals(listOf(FilterOperator.TextContains, FilterOperator.Is), FilterTestRecord.name.serializer.filterOperators())
        assertEquals(listOf(FilterOperator.TextContains, FilterOperator.Is), FilterTestRecord.email.serializer.filterOperators())
        assertEquals(listOf(FilterOperator.Is, FilterOperator.IsOneOf), FilterTestRecord.level.serializer.filterOperators())
        assertEquals(listOf(FilterOperator.Is, FilterOperator.IsOneOf), FilterTestRecord.active.serializer.filterOperators())
        assertEquals(listOf(FilterOperator.AtLeast, FilterOperator.AtMost, FilterOperator.Is), FilterTestRecord.born.serializer.filterOperators())
        assertEquals(listOf(FilterOperator.HasItem), FilterTestRecord.tags.serializer.filterOperators())
        assertEquals(
            listOf(FilterOperator.AtLeast, FilterOperator.AtMost, FilterOperator.Is, FilterOperator.IsSet, FilterOperator.IsNotSet),
            FilterTestRecord.score.serializer.filterOperators(),
        )
        assertEquals(listOf(FilterOperator.IsSet, FilterOperator.IsNotSet), FilterTestRecord.address.serializer.filterOperators())
        assertEquals(listOf(), FilterTestRecord.home.serializer.filterOperators())
    }

    @Test
    fun handWrittenConditionsInTheProducedShapeAreRecognised() {
        assertEquals(row(FilterTestRecord.name, FilterOperator.TextContains, "ann"), condition { it.name contains "ann" }.read())
        assertEquals(row(FilterTestRecord.email, FilterOperator.TextContains, "ex"), condition { it.email.raw contains "ex" }.read())
        assertEquals(row(FilterTestRecord.bib, FilterOperator.AtLeast, 5), condition { it.bib gte 5 }.read())
        assertEquals(row(FilterTestRecord.score, FilterOperator.AtMost, 5), condition { it.score.notNull lte 5 }.read())
        assertEquals(row(FilterTestRecord.score, FilterOperator.IsNotSet, null), condition { it.score eq null }.read())
        assertEquals(row(FilterTestRecord.score, FilterOperator.IsSet, null), condition { it.score neq null }.read())
        assertEquals(row(FilterTestRecord.level, FilterOperator.IsOneOf, setOf(FilterTestLevel.High)), condition { it.level inside setOf(FilterTestLevel.High) }.read())
        assertEquals(row(FilterTestRecord.tags, FilterOperator.HasItem, "fast"), condition { it.tags.any { it eq "fast" } }.read())
        assertEquals(row(FilterTestRecord.address.notNull.city, FilterOperator.TextContains, "pro"), condition { it.address.notNull.city contains "pro" }.read())
    }

    @Test
    fun otherShapesAreNotExpressible() {
        assertNull(condition { (it.name eq "a") or (it.name eq "b") }.read())
        assertNull(condition { !(it.name eq "a") }.read())
        assertNull(condition { it.name.contains("a", ignoreCase = false) }.read())
        assertNull(condition { it.bib gt 5 }.read())
        assertNull(condition { it.score eq 5 }.read(), "a nullable field compared without notNull")
        assertNull(condition { (it.bib gte 5) and (it.bib lte 9) }.read(), "an And is several parts, not one")
        assertNull(condition { it.name.mapCondition(Condition.RegexMatches("a.*")) }.read())
    }

    @Test
    fun alwaysIsZeroPartsAndBack() {
        assertEquals(listOf(), Condition.Always.andParts())
        assertEquals(Condition.Always, listOf<Condition<FilterTestRecord>>().joinedWithAnd())
    }

    @Test
    fun aSingleConditionIsOnePart() {
        val single = condition { it.bib gte 5 }
        assertEquals(listOf(single), single.andParts())
    }

    @Test
    fun inexpressiblePartsSurviveEditsAroundThem() {
        val or = condition { (it.name eq "a") or (it.name eq "b") }
        val nested = condition { (it.bib gte 5) and (it.bib lte 9) }
        val bib = condition { it.bib gte 5 }
        val original = Condition.And(listOf(or, bib, nested))

        val edited = original.andParts().map { part ->
            val row = (part as Condition<Any?>).toFilterRow(type)
            if (row == null) part else row.copy(value = 6).toCondition() as Condition<FilterTestRecord>
        }.joinedWithAnd()
        assertEquals(Condition.And(listOf(or, condition { it.bib gte 6 }, nested)), edited)

        assertEquals(Condition.And(listOf(or, nested)), (original.andParts() - bib).joinedWithAnd())
        assertEquals(Condition.And(listOf(or, bib, nested, bib)), (original.andParts() + bib).joinedWithAnd())
    }

    @Test
    fun everyOfferedFieldStartsARowThatReadsBack() {
        for (path in filterablePaths(type)) {
            for (operator in path.serializer.filterOperators()) {
                val row = FilterRow(path, operator, path.defaultValue(operator))
                assertEquals(row, row.toCondition().toFilterRow(type), "$path $operator")
            }
        }
    }

    @Test
    fun indexedFieldsAreOfferedFirstAndNestedFieldsAreOffered() {
        val paths: List<Optic<*, *>> = filterablePaths(type)
        assertEquals<Optic<*, *>>(FilterTestRecord.bib, paths.first())
        assertTrue(FilterTestRecord.address.notNull.city in paths, paths.toString())
        assertTrue(FilterTestRecord.home !in paths,"a non-null object has no operators of its own: $paths")
        assertTrue(paths.none { it.fields.size == 2 && it.fields.first() == FilterTestRecord.email }, "a value class isn't opened up: $paths")
    }

    @Test
    fun aDateRangeIsFilteredByItsEnds() {
        val type = StatusTestRecord.serializer() as KSerializer<Any?>
        val paths: List<Optic<*, *>> = filterablePaths(type)
        assertTrue(StatusTestRecord.employed.start in paths, paths.toString())
        assertTrue(StatusTestRecord.employed.endInclusive in paths, paths.toString())
        assertTrue(StatusTestRecord.season.endInclusive in paths, paths.toString())
        assertTrue(StatusTestRecord.employed !in paths && StatusTestRecord.season !in paths, "a range has no operator of its own: $paths")
        for (path in paths.filter { it.fields.first().name in setOf("employed", "season", "trial") }) {
            path as Optic<Any?, Any?>
            for (operator in path.serializer.filterOperators()) {
                val row = FilterRow(path, operator, path.defaultValue(operator))
                assertEquals(row, row.toCondition().toFilterRow(type), "$path $operator")
            }
        }
    }
}
