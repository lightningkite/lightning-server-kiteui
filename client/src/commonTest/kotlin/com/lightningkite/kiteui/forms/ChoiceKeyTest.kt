package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.services.database.SerializationRegistry
import com.lightningkite.services.database.VirtualInstance
import com.lightningkite.services.database.VirtualTypeReference
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.modules.EmptySerializersModule
import kotlin.test.Test
import kotlin.test.assertEquals

class ChoiceKeyTest {
    private val module = FormModule()
    private val tasks = ListSerializer(PlacesTask.serializer())

    @Test
    fun aValueIsKeyedByPlaceModelAndPath() {
        val context = RenderContext(String.serializer(), location = FieldLocation(Constant(PlacesTask()), PlacesTask.due), place = Place.Line)
        assertEquals(ChoiceKey("Line:Task.due"), module.choiceKey(context))
    }

    @Test
    fun aRecordIsKeyedByPlaceModelAndTheViewEnclosingIt() {
        val context = RenderContext(PlacesTask.serializer(), place = Place.Card, enclosing = listOf(Enclosure(Place.Page, RendererId("board"))))
        assertEquals(ChoiceKey("Card:Task/board"), module.choiceKey(context))
    }

    @Test
    fun aCollectionOnAPageIsKeyedByPlaceModelAndRoute() {
        val context = RenderContext(tasks, place = Place.Page, route = "/tasks")
        assertEquals(ChoiceKey("Page:Task@/tasks"), module.choiceKey(context))
    }

    @Test
    fun aCollectionInADetailIsKeyedByPlaceOwnerAndPath() {
        val context = RenderContext(tasks, location = FieldLocation(Constant(PlacesFamily()), PlacesFamily.children), place = Place.Section)
        assertEquals(ChoiceKey("Section:Family.children"), module.choiceKey(context))
    }

    @Test
    fun rememberedChoicesAreStoredAsAPlainJsonObject() {
        val choices = mapOf(ChoiceKey("Page:Task@/tasks") to RendererId("list"))
        val serializer = MapSerializer(ChoiceKey.serializer(), RendererId.serializer())
        val json = Json.encodeToString(serializer, choices)
        assertEquals("""{"Page:Task@/tasks":"list"}""", json)
        assertEquals(choices, Json.decodeFromString(serializer, json))
    }

    @Test
    fun aSectionWithNoFieldIsKeyedByPlaceModelAndRoute() {
        val context = RenderContext(tasks, place = Place.Section, route = "/families/{id}#family")
        assertEquals(ChoiceKey("Section:Task@/families/{id}#family"), module.choiceKey(context))
    }

    @Test
    fun aValueWithNoLocationIsKeyedByPlaceAndSerialName() {
        assertEquals(ChoiceKey("Line:kotlin.String"), module.choiceKey(RenderContext(String.serializer(), place = Place.Line)))
        assertEquals(ChoiceKey("Line:kotlin.String"), module.choiceKey(RenderContext(String.serializer().nullable, place = Place.Line)))
    }

    @Test
    fun aFieldWhoseModelIsUnknownIsKeyedByPlaceAndSerialNameWithOneWarning() {
        // A virtual field from a registry that doesn't hold its struct, so nothing says which model declares it.
        val registry = SerializationRegistry(EmptySerializersModule()).also { it.registerVirtualDeep(PlacesTask.serializer()) }
        @Suppress("UNCHECKED_CAST")
        val virtualTask = VirtualTypeReference("Task", listOf(), false).serializer(registry, mapOf()) as KSerializer<Any?>
        val due = virtualTask.fields!!.first { it.name == "due" } as Field.FromVirtualField
        val orphan = Field.FromVirtualField(due.source, SerializationRegistry(EmptySerializersModule()), mapOf())
        @Suppress("UNCHECKED_CAST")
        val record = Constant(null) as Reactive<VirtualInstance>
        val context = RenderContext(String.serializer(), location = FieldLocation(record, orphan), place = Place.Line)

        assertEquals(ChoiceKey("Line:kotlin.String"), module.choiceKey(context))
        assertEquals(ChoiceKey("Line:kotlin.String"), module.choiceKey(context))
        assertEquals(setOf("Line due"), module.warnedUnknownOwners)
    }

    @Test
    fun aPageOfOneRecordIsKeyedByPlaceAndSerialName() {
        assertEquals(ChoiceKey("Page:Task"), module.choiceKey(RenderContext(PlacesTask.serializer(), place = Place.Page, route = "/tasks/1")))
    }
}
