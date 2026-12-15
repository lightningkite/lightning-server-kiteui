package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.navigation.PageNavigator
import com.lightningkite.kiteui.navigation.Routes
import com.lightningkite.kiteui.navigation.pageNavigator
import com.lightningkite.kiteui.testing.UiTestScope
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.contains
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.gte
import com.lightningkite.services.database.inside
import com.lightningkite.services.database.lte
import com.lightningkite.services.database.or
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay

class SimpleConditionRenderingTest {
    private val module = FormModule().apply { defaults() }
    private val nameContainsAnn = Condition<FilterTestRecord> { it.name contains "ann" }
    private val bibAtLeast5 = Condition<FilterTestRecord> { it.bib gte 5 }
    private val nameIsAOrB = Condition<FilterTestRecord> { (it.name eq "a") or (it.name eq "b") }

    /** Paths of the visible buttons, in order: each row's remove button, then "Add filter". */
    private suspend fun UiTestScope.buttons(): List<String> =
        snapshot().lines().filter { it.contains(": Button [click]") }.map { it.trim().substringBefore(":") }

    @Test
    fun simpleIsTheDefaultForDataClassesOnly() {
        assertEquals(
            listOf("simple-filter", "condition-fill-in", "options"),
            module.editOptions(RenderContext(Condition.serializer(FilterTestRecord.serializer()))).map { it.id.raw },
        )
        assertEquals(listOf("condition-fill-in", "options"), module.editOptions(RenderContext(Condition.serializer(String.serializer()))).map { it.id.raw })
    }

    @Test
    fun rendersARowPerFilter() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.And(listOf(nameContainsAnn, bibAtLeast5)))
        uiTest(content = { form(module, condition) }) {
            val snapshot = snapshot()
            for (expected in listOf("\"Name\"", "\"contains\"", "\"Bib\"", "\"at least\"", "\"5.0\"")) {
                assertTrue(snapshot.contains(expected), "$expected:\n$snapshot")
            }
            assertNotNull(findWithAction("ann", "setValue"), snapshot)
        }
    }

    @Test
    fun changingAValueUpdatesTheCondition() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.And(listOf(nameContainsAnn, bibAtLeast5)))
        uiTest(content = { form(module, condition) }) {
            setValue(assertNotNull(findWithAction("ann", "setValue"), snapshot()).path, "bea")
            val expected = Condition.And(listOf(Condition<FilterTestRecord> { it.name contains "bea" }, bibAtLeast5))
            waitFor(description = "the condition to read name contains bea") { condition.value == expected }
        }
    }

    @Test
    fun changingTheOperatorKeepsAValueOfTheSameType() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.And(listOf(bibAtLeast5)))
        uiTest(content = { form(module, condition) }) {
            setValue(assertNotNull(findWithAction("at least", "setValue"), snapshot()).path, "at most")
            val expected = Condition.And(listOf(Condition<FilterTestRecord> { it.bib lte 5 }))
            waitFor(description = "the bib filter to become at most 5") { condition.value == expected }
        }
    }

    @Test
    fun removingRowsDownToAlways() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.And(listOf(nameContainsAnn, bibAtLeast5)))
        uiTest(content = { form(module, condition) }) {
            click(buttons().first())
            waitFor(description = "the name filter to be removed") { condition.value == Condition.And(listOf(bibAtLeast5)) }
            waitFor(description = "one row left") { buttons().size == 2 }
            click(buttons().first())
            waitFor(description = "the last filter to be removed") { condition.value == Condition.Always }
        }
    }

    @Test
    fun addingAFilterStartsWithTheFirstOperatorAndDefaultValue() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.Always)
        uiTest(content = { form(module, condition) }) {
            click(findClickable("Add filter").first().path)
            waitFor(description = "the field list to open") { findClickable("Bib").isNotEmpty() }
            click(findClickable("Bib").first().path)
            val expected = Condition.And(listOf(Condition<FilterTestRecord> { it.bib gte 0 }))
            waitFor(description = "a bib filter to be added") { condition.value == expected }
            waitFor(description = "the new row to show") { snapshot().contains("\"at least\"") }
        }
    }

    @Test
    fun aFieldWithNoDefaultAddsNoFilterAndDoesNotThrow() {
        val condition = Signal<Condition<FilterTestEntry>>(Condition.Always)
        uiTest(content = { form(module, condition) }) {
            click(findClickable("Add filter").first().path)
            waitFor(description = "the field list to open") { findClickable("Bib").isNotEmpty() }
            click(findClickable("Bib").first().path)
            waitFor(description = "the field list to close") { findClickable("Bib").isEmpty() }
            assertEquals(Condition.Always, condition.value)
            // Other fields still work.  A button ignores a second click within 500ms of its first.
            delay(600)
            click(findClickable("Add filter").first().path)
            waitFor(description = "the field list to reopen") { findClickable("Name").isNotEmpty() }
            click(findClickable("Name").first().path)
            waitFor(description = "a name filter to be added") { condition.value != Condition.Always }
        }
    }

    @Test
    fun isOneOfOnAReferenceUsesReferencePickers() {
        val captain = Uuid.random()
        val module = FormModule().apply {
            defaults()
            types = listOf(
                TypeInfo(
                    FkTestUser.serializer(),
                    cache = { error("cache not exercised") },
                    page = { null },
                    renderToString = { "Captain $it" },
                ),
            )
        }
        val condition = Signal<Condition<RefTestTeam>>(Condition.And(listOf(Condition { it.captain inside setOf(captain) })))
        uiTest(content = {
            // The picker links to the picked record, and a link needs a navigator to render.
            context.pageNavigator = PageNavigator { Routes(parsers = emptyList(), renderers = emptyMap()) }
            form(module, condition)
        }) {
            waitFor(description = "the picker to name the captain") { snapshot().contains("Captain $captain") }
        }
    }

    @Test
    fun anInexpressiblePartIsReadOnlyAndSurvivesEdits() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.And(listOf(nameIsAOrB, bibAtLeast5)))
        uiTest(content = { form(module, condition) }) {
            val snapshot = snapshot()
            assertTrue(snapshot.contains("\"${nameIsAOrB.toHumanReadableString()}\""), snapshot)
            assertTrue(findAll("Name").none { "setValue" in it.actions }, snapshot)
            setValue(assertNotNull(findWithAction("5.0", "setValue"), snapshot).path, "7")
            val expected = Condition.And(listOf(nameIsAOrB, Condition<FilterTestRecord> { it.bib gte 7 }))
            waitFor(description = "the bib to change and the Or to stay") { condition.value == expected }
        }
    }

    @Test
    fun chipsShowAndRemoveEachPart() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.And(listOf(nameIsAOrB, bibAtLeast5)))
        uiTest(content = { with(module) { conditionChips(condition) } }) {
            val snapshot = snapshot()
            assertTrue(snapshot.contains("\"${nameIsAOrB.toHumanReadableString()}\""), snapshot)
            assertTrue(snapshot.contains("\"${bibAtLeast5.toHumanReadableString()}\""), snapshot)
            click(buttons().first())
            waitFor(description = "the Or to be removed") { condition.value == Condition.And(listOf(bibAtLeast5)) }
        }
    }

    @Test
    fun chipsShowNothingForAlways() {
        val condition = Signal<Condition<FilterTestRecord>>(Condition.Always)
        uiTest(content = { with(module) { conditionChips(condition) } }) {
            assertTrue(!snapshot().contains("TextView"), snapshot())
        }
    }
}
