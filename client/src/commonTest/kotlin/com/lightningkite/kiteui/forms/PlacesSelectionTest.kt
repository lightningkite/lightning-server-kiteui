@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.data.AdminTitleFields
import com.lightningkite.services.data.Multiline
import com.lightningkite.services.database.SerializationRegistry
import com.lightningkite.services.database.VirtualTypeReference
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.modules.EmptySerializersModule
import kotlin.test.Test
import kotlin.test.assertEquals

class PlacesSelectionTest {
    private val module = FormModule()

    private fun <T> RenderContext<T>.chosen(): String? = module.viewRenderer(this)?.id?.raw
    private fun <T> RenderContext<T>.offered(): List<String> = module.options(this).map { it.id.raw }
    private fun string(place: Place = Place.Line, enclosing: List<Enclosure> = emptyList()) =
        RenderContext(String.serializer(), place = place, enclosing = enclosing)

    private val notes = RenderContext(
        String.serializer(),
        PlacesTask.notes.serializableAnnotations,
        FieldLocation(Constant(PlacesTask()), PlacesTask.notes),
        place = Place.Line,
    )

    @Test
    fun eachPlaceFallsBackAlongItsChain() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("line"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Section, TestView("section"))
        assertEquals(
            mapOf(
                Place.Line to "line", Place.Block to "line", Place.Title to "line", Place.Card to "line",
                Place.Detail to "line", Place.Section to "section", Place.Page to "section",
            ),
            Place.entries.associateWith { string(it).chosen() },
        )
        module.register(TypeMatch.exactly(String.serializer()), Place.Block, TestView("block"))
        assertEquals("block", string(Place.Detail).chosen())
        assertEquals("line", string(Place.Title).chosen())
    }

    @Test
    fun aPlaceWithOnlyACatchAllFallsBackToASpecificRenderer() {
        module.register(TypeMatch.anything, Place.Block, TestView("json", developer = true))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("text"))
        assertEquals("text", string(Place.Block).chosen())
    }

    @Test
    fun withinAppliesOnlyInsideItsEnclosure() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("inCard"), within = Enclosure(Place.Card))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("onBoard"), within = Enclosure(Place.Page, RendererId("board")))

        assertEquals("plain", string().chosen())
        assertEquals("inCard", string(enclosing = listOf(Enclosure(Place.Page, RendererId("table")), Enclosure(Place.Card))).chosen())
        assertEquals("plain", string(enclosing = listOf(Enclosure(Place.Page, RendererId("table")))).chosen())
        assertEquals("onBoard", string(enclosing = listOf(Enclosure(Place.Page, RendererId("board")))).chosen())
    }

    @Test
    fun aScopedRendererBeatsAMoreSpecificUnscopedOne() {
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("inCard"), within = Enclosure(Place.Card))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("exact"))
        assertEquals("inCard", string(enclosing = listOf(Enclosure(Place.Card))).chosen())
    }

    @Test
    fun specificityOrdersFieldAnnotatedExactlyShapeKindAnything() {
        // Registered least specific last, so only specificity can put them in this order.
        module.registeringLibrary = true
        module.register(TypeMatch.field(PlacesTask.notes), Place.Line, TestView("field"))
        module.register(TypeMatch.annotated(Multiline::class, TypeMatch.exactly(String.serializer())), Place.Line, TestView("annotated"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("exactly"))
        module.register(TypeMatch.shape("text") { it.kind == PrimitiveKind.STRING }, Place.Line, TestView("shape"))
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("kind"))
        module.register(TypeMatch.anything, Place.Line, TestView("anything"))
        assertEquals(listOf("field", "annotated", "exactly", "shape", "kind", "anything"), notes.offered())
    }

    @Test
    fun aLaterRegistrationBeatsAnEarlierOneAtTheSameLevel() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("earlier"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("later"))
        assertEquals("later", string().chosen())
    }

    @Test
    fun alternativeAndDeveloperRenderersAreNeverTheDefault() {
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("alternative", alternative = true))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("developer", developer = true))
        assertEquals("plain", string().chosen())
    }

    @Test
    fun developerRenderersAreOfferedOnlyWhenAllowed() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("developer", developer = true))
        assertEquals(listOf("plain"), string().offered())
        module.offerDeveloperRenderers = true
        assertEquals(listOf("plain", "developer"), string().offered())
    }

    @Test
    fun aDeveloperRendererThatIsTheOnlyCandidateIsTheDefault() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("hex", developer = true))
        assertEquals("hex", string().chosen())
        assertEquals(listOf("hex"), string().offered())
    }

    @Test
    fun aRememberedChoiceWinsWhileItIsOffered() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("other", alternative = true))
        module.remembered = Signal(mapOf(module.choiceKey(string()) to RendererId("other")))
        assertEquals("other", string().chosen())
    }

    @Test
    fun aStaleRememberedChoiceIsIgnored() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("developer", developer = true))
        module.remembered = Signal(mapOf(module.choiceKey(string()) to RendererId("removed")))
        assertEquals("plain", string().chosen())
        module.remembered = Signal(mapOf(module.choiceKey(string()) to RendererId("developer")))
        assertEquals("plain", string().chosen(), "a developer renderer that isn't offered can't be chosen")
    }

    @Test
    fun optionsListTheDefaultThenTheLibraryDefaultsItOverridesThenAlternativesThenDeveloperOnes() {
        module.registeringLibrary = true
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("libraryText"))
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("libraryKind"))
        module.register(TypeMatch.anything, Place.Line, TestView("json", developer = true))
        module.registeringLibrary = false
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("appText"))
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("appKind"))
        module.register(TypeMatch.shape("text") { true }, Place.Line, TestView("chips", alternative = true))
        assertEquals(listOf("appText", "libraryText", "libraryKind", "chips"), string().offered())
        module.offerDeveloperRenderers = true
        assertEquals(listOf("appText", "libraryText", "libraryKind", "chips", "json"), string().offered())
    }

    @Test
    fun fitsFalseRemovesACandidate() {
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView<String>("short", fitsWhen = { it.place == Place.Block }))
        assertEquals("plain", string().chosen())
        assertEquals(listOf("plain"), string().offered())
    }

    @Test
    fun anUnmatchedTypeWarnsOnceAndGetsTheCatchAll() {
        module.register(TypeMatch.exactly(Int.serializer()), Place.Line, TestView("number"))
        module.register(TypeMatch.anything, Place.Line, TestView("anything"))
        assertEquals("anything", notes.chosen())
        assertEquals("anything", notes.chosen())
        assertEquals(setOf("kotlin.String notes"), module.warnedUnmatched)
    }

    @Test
    fun withNothingRegisteredAValueIsJsonWithOneWarningThatSaysSo() {
        assertEquals(JsonText.id.raw, string().chosen())
        assertEquals(JsonText.id.raw, string(Place.Section).chosen())
        assertEquals(JsonText.id.raw, module.editRenderer(string()).id.raw)
        assertEquals(JsonText.id.raw, string().chosen())
        assertEquals(setOf("view kotlin.String Line", "view kotlin.String Section", "edit kotlin.String"), module.warnedUnmatched)
    }

    @Test
    fun whereOnlyAlternativesApplyTheFirstOfThemIsDrawn() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("calendar", alternative = true))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("board", alternative = true))
        module.register(TypeMatch.exactly(String.serializer()), TestView("picker", alternative = true))
        assertEquals("board", string().chosen())
        assertEquals(listOf("board", "calendar"), string().offered())
        assertEquals("picker", module.editRenderer(string()).id.raw)
        assertEquals(emptySet(), module.warnedUnmatched)
    }

    @Test
    fun aSectionWithNothingOfItsOwnReadsAsABlock() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("line"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Block, TestView("block"))
        assertEquals("block", string(Place.Section).chosen())
        assertEquals("block", string(Place.Page).chosen())
    }

    @Test
    fun aNullableTypeMatchesTheSameViewRegistrationsButNotTheSameEditors() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("text"))
        module.register(TypeMatch.exactly(String.serializer()), TestView("textInput"))
        module.register(TypeMatch.exactly(String.serializer().nullable), TestView("optionalTextInput"))
        val nullable = RenderContext(String.serializer().nullable, place = Place.Line)
        assertEquals("text", nullable.chosen())
        assertEquals(listOf("optionalTextInput"), module.editOptions(nullable).map { it.id.raw })
        assertEquals(listOf("textInput"), module.editOptions(string()).map { it.id.raw })
    }

    @Suppress("UNCHECKED_CAST")
    private val virtualTask: KSerializer<Any?> = SerializationRegistry(EmptySerializersModule())
        .also { it.registerVirtualDeep(PlacesTask.serializer()) }
        .let { VirtualTypeReference(PlacesTask.serializer().descriptor.serialName, listOf(), false).serializer(it, mapOf()) as KSerializer<Any?> }

    @Test
    fun aVirtualDescriptorMatchesKindShapeAndExactly() {
        val virtual = RenderContext(virtualTask, place = Place.Card)
        module.register(TypeMatch.kind(StructureKind.CLASS), Place.Card, TestView("kind"))
        assertEquals("kind", virtual.chosen())
        module.register(TypeMatch.shape("has a due date") { "due" in it.elementNames }, Place.Card, TestView("shape"))
        assertEquals("shape", virtual.chosen())
        module.register(TypeMatch.exactly(PlacesTask.serializer()), Place.Card, TestView("exactly"))
        assertEquals("exactly", virtual.chosen())
    }

    @Test
    fun annotatedMatchesAFieldAnnotationOnARealOrVirtualField() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("text"))
        module.register(TypeMatch.annotated(Multiline::class, TypeMatch.exactly(String.serializer())), Place.Line, TestView("multiline"))
        val virtualNotes = virtualTask.fields!!.first { it.name == "notes" }
        val virtualSummary = virtualTask.fields!!.first { it.name == "summary" }
        assertEquals("multiline", notes.chosen())
        assertEquals("multiline", RenderContext(String.serializer(), virtualNotes.serializableAnnotations, place = Place.Line).chosen())
        assertEquals("text", RenderContext(String.serializer(), virtualSummary.serializableAnnotations, place = Place.Line).chosen())
    }

    @Test
    fun annotatedMatchesATypeAnnotationOnARealOrVirtualDescriptor() {
        module.register(TypeMatch.kind(StructureKind.CLASS), Place.Card, TestView("fields"))
        module.register(TypeMatch.annotated(AdminTitleFields::class, TypeMatch.kind(StructureKind.CLASS)), Place.Card, TestView("titled"))
        assertEquals("titled", RenderContext(PlacesTask.serializer(), place = Place.Card).chosen())
        assertEquals("titled", RenderContext(virtualTask, place = Place.Card).chosen())
        assertEquals("fields", RenderContext(PlacesFamily.serializer(), place = Place.Card).chosen())
    }
}
