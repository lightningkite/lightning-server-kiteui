@file:OptIn(ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.ExperimentalKiteUi
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.kiteui.views.l2.table
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Overrides scoped by place, field or enclosure, drawn through the library's own renderers. */
class PlacesInRenderersTest {
    private object Shouted : ViewRenderer<String> {
        override val id = RendererId("shouted")
        override val name = "Shouted"
        override val intent = "Shows text in capitals, to tell it from the library's."

        context(module: FormModule)
        override fun ElementWriter.CanAddTheme.view(context: RenderContext<String>, value: Reactive<String>) {
            text { ::content { value().uppercase() } }
        }
    }

    private val task = Constant(PlacesTask(summary = "walk dog", due = "friday"))

    @Test
    fun aFieldOverrideInALineChangesThatColumnsCellsAndNothingElse() {
        val module = FormModule().apply {
            defaults()
            register(RendererMatch(specificField = FieldsTestRacer.club, priority = 3.0), Place.Line, Shouted)
        }
        val racers = listOf(FieldsTestRacer(name = "Ann", club = "Striders"))
        uiTest(content = {
            col {
                debugName = "page"
                table(Constant(racers), Constant(listOf(FieldsTestRacer.name, FieldsTestRacer.club).map { ColumnInfo(it).tableColumn(module) }))
            }
        }) {
            assertTextVisible("STRIDERS", "page")
            assertTextVisible("Ann", "page")
            assertFalse("ANN" in snapshot("page"), snapshot("page"))
        }
    }

    @Test
    fun aFieldOverrideAtTitleChangesOnlyTheHeading() {
        val module = FormModule().apply {
            defaults()
            register(RendererMatch(specificField = PlacesTask.summary, priority = 3.0), Place.Title, Shouted)
        }
        uiTest(content = { module.view(RenderContext(PlacesTask.serializer(), place = Place.Title), task)() }) {
            waitForText("WALK DOG")
        }
        uiTest(content = { module.view(RenderContext(PlacesTask.serializer(), place = Place.Line), task)() }) {
            waitForText("walk dog")
            assertFalse("WALK DOG" in snapshot(), snapshot())
        }
        uiTest(content = { module.view(RenderContext(PlacesTask.serializer(), place = Place.Block), task)() }) {
            waitForText("walk dog")
            assertFalse("WALK DOG" in snapshot(), snapshot())
        }
    }

    @Test
    fun aLibraryRendererRegisteredForOneFieldAtTitleDrawsOnlyThatHeading() {
        val module = FormModule().apply {
            defaults()
            register(RendererMatch(specificField = PlacesTask.summary, priority = 3.0), Place.Title, MultilineTextRenderer)
        }
        fun summaryAt(place: Place) = RenderContext(String.serializer(), location = FieldLocation(task, PlacesTask.summary), place = place)
        assertEquals(MultilineTextRenderer.id, module.viewRenderer(summaryAt(Place.Title)).id)
        assertEquals(TextViewRenderer.id, module.viewRenderer(summaryAt(Place.Line)).id)
        assertEquals(TextViewRenderer.id, module.viewRenderer(RenderContext(String.serializer(), location = FieldLocation(task, PlacesTask.due), place = Place.Title)).id)
    }

    @Test
    fun aRegistrationWithinTheListReachesTheFieldsOfItsRecordsAndNothingOutside() {
        val module = FormModule().apply {
            // Within the list as the section it is registered at, though the page asks for Page and falls back to it.
            register(RendererMatch.type(String.serializer(), priority = 3.0), Place.Line, Shouted, within = Enclosure(Place.Section, ListCardsRenderer.id))
            defaults()
            remembered = Signal(mapOf(ChoiceKey("Page:Task@/tasks") to ListCardsRenderer.id))
        }
        val page = RenderContext(ListSerializer(PlacesTask.serializer()), place = Place.Page, route = "/tasks")
        uiTest(content = { module.view(page, Constant(listOf(task.value)))() }) {
            waitForText("WALK DOG")
        }
        uiTest(content = { module.view(RenderContext(PlacesTask.serializer(), place = Place.Block), task)() }) {
            waitForText("walk dog")
            assertFalse("WALK DOG" in snapshot(), snapshot())
        }
    }

    @Test
    fun valuesThatAreNotCollectionsReadAsABlockAtASectionOrPage() {
        val module = FormModule().apply { defaults() }
        uiTest(content = {
            col {
                module.view(RenderContext(SetSerializer(String.serializer()), place = Place.Section), Constant(setOf("red", "blue")))()
                module.view(RenderContext(Boolean.serializer(), place = Place.Page), Constant(true))()
                module.view(RenderContext(MapSerializer(String.serializer(), Int.serializer()), place = Place.Section), Constant(mapOf("laps" to 3)))()
            }
        }) {
            for (shown in listOf("red", "blue", "✓", "laps", "3")) waitForText(shown)
            assertEquals(emptySet(), module.warned)
        }
    }

    @Test
    fun withNothingRegisteredAValueIsDrawnAsJson() {
        val module = FormModule()
        uiTest(content = { module.view(RenderContext(PlacesTask.serializer(), place = Place.Section), task)() }) {
            waitForText("walk dog")
            assertEquals(setOf("view Task Section"), module.warned)
        }
    }

    @Test
    fun theItemsOfTwoListFieldsOfOneTypeAreRememberedApart() {
        val keys = mutableSetOf<ChoiceKey>()
        val recorder = object : ViewRenderer<PlacesTask> {
            override val id = RendererId("recorder")
            override val name = "Recorder"
            override val intent = "Notes the choice key of each record it draws."

            context(module: FormModule)
            override fun ElementWriter.CanAddTheme.view(context: RenderContext<PlacesTask>, value: Reactive<PlacesTask>) {
                keys += module.choiceKey(context)
                text("recorded")
            }
        }
        val module = FormModule().apply {
            defaults()
            for (place in Place.entries) register(RendererMatch.type(PlacesTask.serializer(), priority = 3.0), place, recorder)
            remembered = Signal(
                mapOf(
                    ChoiceKey("Block:Family.children") to ListCardsRenderer.id,
                    ChoiceKey("Block:Family.chores") to ListCardsRenderer.id,
                )
            )
        }
        val family = Constant(PlacesFamily(children = listOf(PlacesTask()), chores = listOf(PlacesTask())))
        uiTest(content = { module.view(RenderContext(PlacesFamily.serializer(), place = Place.Block), family)() }) {
            waitFor(description = "both lists' items to be drawn") { keys.size == 2 }
            assertEquals(2, keys.size, keys.toString())
            assertTrue(keys.any { "Family.children" in it.raw } && keys.any { "Family.chores" in it.raw }, keys.toString())
        }
    }
}
