package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.validated
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.StructureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RendererMenuTest {
    private val racer = Signal(FieldsTestRacer(name = "Ann", bib = 7))
    private val racers = ListSerializer(FieldsTestRacer.serializer())
    private val remembered = Signal(mapOf<ChoiceKey, RendererId>())
    private fun module(developer: Boolean) = FormModule().apply {
        remembered = this@RendererMenuTest.remembered
        defaults()
        offerDeveloperRenderers = developer
    }

    @Test
    fun choosingAFieldsRendererRemembersItAndRedrawsTheField() {
        val module = module(developer = true)
        uiTest(content = { with(module) { fieldView(racer as Reactive<FieldsTestRacer>, FieldsTestRacer.name) } }) {
            assertTrue("\"Ann\"" in snapshot() && "\"\"Ann\"\"" !in snapshot(), snapshot())
            val menu = assertNotNull(findClickable("MenuButton").firstOrNull(), snapshot())
            click(menu.path)
            val json = assertNotNull(findClickable("JSON (developer)").firstOrNull(), snapshot())
            click(json.path)
            waitFor(description = "the choice to be remembered") { remembered.value.isNotEmpty() }
            assertEquals(mapOf(ChoiceKey("Block:com.lightningkite.kiteui.forms.FieldsTestRacer.name") to RendererId("json")), remembered.value)
            waitFor(description = "the name to be drawn as JSON") { "\"\"Ann\"\"" in snapshot() }
        }
    }

    @Test
    fun anEditorsChoiceRedrawsTheEditor() {
        val module = module(developer = true)
        uiTest(content = { with(module) { fieldForm(racer.validated(), FieldsTestRacer.bib) } }) {
            click(assertNotNull(findClickable("MenuButton").firstOrNull(), snapshot()).path)
            click(assertNotNull(findClickable("Hex (developer)").firstOrNull(), snapshot()).path)
            waitFor(description = "the bib to be edited in hex") { findWithAction("0x00000007", "setValue") != null }
        }
    }

    @Test
    fun aStaleRememberedChoiceIsIgnored() {
        remembered.value = mapOf(ChoiceKey("Block:com.lightningkite.kiteui.forms.FieldsTestRacer.name") to RendererId("gone"))
        val module = module(developer = true)
        uiTest(content = { with(module) { fieldView(racer as Reactive<FieldsTestRacer>, FieldsTestRacer.name) } }) {
            assertNotNull(findClickable("MenuButton").firstOrNull(), snapshot())
            assertTrue("\"Ann\"" in snapshot() && "\"\"Ann\"\"" !in snapshot(), snapshot())
        }
    }

    @Test
    fun aValueOffersNoChoiceWithoutDeveloperRenderers() {
        uiTest(content = { with(module(developer = false)) { fieldView(racer as Reactive<FieldsTestRacer>, FieldsTestRacer.name) } }) {
            waitForText("Ann")
            assertEquals(null, findClickable("MenuButton").firstOrNull(), snapshot())
            assertTrue("Show as" !in snapshot(), snapshot())
        }
    }

    @Test
    fun aCollectionOffersItsAlternativesWithoutDeveloperRenderers() {
        val module = module(developer = false)
        val section = RenderContext(racers, place = Place.Section, route = "/racers")
        uiTest(content = { with(module) { rendererMenu(section, module.options(section)) } }) {
            assertTrue("Table" !in snapshot(), "the closed menu is only its three dots, naming no option:\n${snapshot()}")
            click(assertNotNull(findClickable("MenuButton").firstOrNull(), snapshot()).path)
            assertTrue("Shows the records as rows of a table" in snapshot(), snapshot())
            assertTrue("CSV" !in snapshot(), snapshot())
            click(assertNotNull(findClickable("List").firstOrNull(), snapshot()).path)
            waitFor(description = "the choice to be remembered") { remembered.value.isNotEmpty() }
            assertEquals(mapOf(ChoiceKey("Section:com.lightningkite.kiteui.forms.FieldsTestRacer@/racers") to RendererId("list")), remembered.value)
            assertEquals("list", module.chosen(section).awaitOnce().id.raw)
        }
    }

    @Test
    fun noControlWithASingleOption() {
        val onlyTable = FormModule().apply { register(RendererMatch(requireKinds = setOf(StructureKind.LIST)), Place.Section, TableViewRenderer) }
        val section = RenderContext(racers, place = Place.Section)
        assertEquals(1, onlyTable.options(section).size)
        uiTest(content = { with(onlyTable) { rendererMenu(section, onlyTable.options(section)) } }) {
            assertTrue("Show as" !in snapshot(), snapshot())
        }
    }
}
