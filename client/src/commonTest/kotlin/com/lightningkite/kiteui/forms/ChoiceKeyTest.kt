package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Constant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals

class ChoiceKeyTest {
    private val tasks = ListSerializer(PlacesTask.serializer())

    @Test
    fun aValueIsKeyedByPlaceModelAndPath() {
        val context = RenderContext(String.serializer(), location = FieldLocation(Constant(PlacesTask()), PlacesTask.due), place = Place.Line)
        assertEquals(ChoiceKey("Line:Task.due"), context.choiceKey())
    }

    @Test
    fun aRecordIsKeyedByPlaceModelAndTheViewEnclosingIt() {
        val context = RenderContext(PlacesTask.serializer(), place = Place.Card, enclosing = listOf(Enclosure(Place.Page, RendererId("board"))))
        assertEquals(ChoiceKey("Card:Task/board"), context.choiceKey())
    }

    @Test
    fun aCollectionOnAPageIsKeyedByPlaceModelAndRoute() {
        val context = RenderContext(tasks, place = Place.Page, route = "/tasks")
        assertEquals(ChoiceKey("Page:Task@/tasks"), context.choiceKey())
    }

    @Test
    fun aCollectionInADetailIsKeyedByPlaceOwnerAndPath() {
        val context = RenderContext(tasks, location = FieldLocation(Constant(PlacesFamily()), PlacesFamily.children), place = Place.Section)
        assertEquals(ChoiceKey("Section:Family.children"), context.choiceKey())
    }

    @Test
    fun aValueWithNoLocationIsKeyedByPlaceAndSerialName() {
        assertEquals(ChoiceKey("Line:kotlin.String"), RenderContext(String.serializer(), place = Place.Line).choiceKey())
        assertEquals(ChoiceKey("Line:kotlin.String"), RenderContext(String.serializer().nullable, place = Place.Line).choiceKey())
    }
}
