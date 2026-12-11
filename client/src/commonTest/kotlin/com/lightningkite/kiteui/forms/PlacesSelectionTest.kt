@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.data.AdminTitleFields
import com.lightningkite.services.data.ClosedLocalDateRange
import com.lightningkite.services.data.EmailAddress
import com.lightningkite.services.data.GeoCoordinate
import com.lightningkite.services.data.Cents
import com.lightningkite.services.data.Length
import com.lightningkite.services.data.Multiline
import com.lightningkite.services.data.OngoingLocalDateRange
import com.lightningkite.services.data.PhoneNumber
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.MySealedClassSerializer
import com.lightningkite.services.database.SerializationRegistry
import com.lightningkite.services.database.SortPartSerializer
import com.lightningkite.services.database.VirtualTypeReference
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.files.ServerFile
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.modules.EmptySerializersModule
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

class PlacesSelectionTest {
    private val module = FormModule()

    private fun <T> RenderContext<T>.chosen(): String? = module.viewRenderer(this).id.raw
    private fun <T> RenderContext<T>.offered(): List<String> = module.options(this).map { it.id.raw }
    private fun string(place: Place = Place.Line, enclosing: List<Enclosure> = emptyList()) =
        RenderContext(String.serializer(), place = place, enclosing = enclosing)
    private fun ties(module: FormModule) = module.warned.filter { it.startsWith("tie") }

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

    // 1. Candidates are the registrations whose match accepts the context, whose `within` is satisfied and whose
    // priority isn't null.
    @Test
    fun withinMakesACandidateOnlyInsideItsEnclosure() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("inCard", priority = { 2f }), within = Enclosure(Place.Card))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("onBoard", priority = { 2f }), within = Enclosure(Place.Page, RendererId("board")))

        assertEquals("plain", string().chosen())
        assertEquals("inCard", string(enclosing = listOf(Enclosure(Place.Page, RendererId("table")), Enclosure(Place.Card))).chosen())
        assertEquals("plain", string(enclosing = listOf(Enclosure(Place.Page, RendererId("table")))).chosen())
        assertEquals("onBoard", string(enclosing = listOf(Enclosure(Place.Page, RendererId("board")))).chosen())
    }

    @Test
    fun aNullPriorityRemovesACandidate() {
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView<String>("short", priority = { if (it.place == Place.Block) 2f else null }))
        assertEquals("plain", string().chosen())
        assertEquals(listOf("plain"), string().offered())
        assertEquals(emptyList(), ties(module))
    }

    @Test
    fun aPriorityThatReadsTheContextChangesTheDefaultBetweenContexts() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("text"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView<String>("long", priority = { if (it.hasAnnotation(Annotations.Multiline)) 2f else 0.5f }))
        assertEquals("text", string().chosen())
        assertEquals("long", notes.chosen())
        assertEquals(listOf("long", "text"), notes.offered())
    }

    // 2. Developer renderers are left out unless allowed, except where nothing else applies.
    @Test
    fun developerRenderersAreOfferedOnlyWhenAllowed() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("plain"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("developer", developer = true, priority = { 2f }))
        assertEquals(listOf("plain"), string().offered())
        module.offerDeveloperRenderers = true
        assertEquals(listOf("plain", "developer"), string().offered())
        assertEquals("plain", string().chosen())
    }

    @Test
    fun aDeveloperRendererIsTheDefaultOnlyWhereNothingElseApplies() {
        module.register(TypeMatch.anything, Place.Line, TestView("json", developer = true, priority = { 0.1f }))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("hex", developer = true, priority = { 0.5f }))
        assertEquals("hex", string().chosen())
        assertEquals(listOf("hex", "json"), string().offered())
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("calendar", alternative = true))
        assertEquals("calendar", string().chosen())
        assertEquals(listOf("calendar"), string().offered())
    }

    // 3. The default is the highest priority that is neither an alternative nor a developer renderer.
    @Test
    fun theHighestPriorityIsTheDefaultWhateverTheRegistrationOrder() {
        val registrations = listOf(
            TypeMatch.field(PlacesTask.notes) to TestView<String>("field", priority = { 0.3f }),
            TypeMatch.annotated(Multiline::class, TypeMatch.exactly(String.serializer())) to TestView("annotated", priority = { 1.5f }),
            TypeMatch.exactly(String.serializer()) to TestView("exactly", priority = { 2.5f }),
            TypeMatch.kind(PrimitiveKind.STRING) to TestView("kind", priority = { 0.7f }),
        )
        for (seed in 0 until 5) {
            val module = FormModule()
            @Suppress("UNCHECKED_CAST")
            for ((match, renderer) in registrations.shuffled(Random(seed))) module.register(match as TypeMatch<String>, Place.Line, renderer)
            assertEquals(listOf("exactly", "annotated", "kind", "field"), module.options(notes).map { it.id.raw })
        }
    }

    @Test
    fun alternativeAndDeveloperRenderersAreNeverTheDefault() {
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("plain", priority = { 0.1f }))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("alternative", alternative = true, priority = { 5f }))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("developer", developer = true, priority = { 5f }))
        assertEquals("plain", string().chosen())
    }

    @Test
    fun whereOnlyAlternativesApplyTheHighestIsDrawn() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("calendar", alternative = true))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("board", alternative = true, priority = { 2f }))
        module.register(TypeMatch.exactly(String.serializer()), TestView("picker", alternative = true))
        assertEquals("board", string().chosen())
        assertEquals(listOf("board", "calendar"), string().offered())
        assertEquals("picker", module.editRenderer(string()).id.raw)
        assertEquals(emptySet(), module.warned)
    }

    // 4. A tie at the top warns once and uses the renderer registered first.
    @Test
    fun aTieAtTheTopWarnsOnceAndUsesTheFirstRegistered() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("first"))
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("second"))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("lower", priority = { 0.5f }))
        assertEquals("first", string().chosen())
        assertEquals("first", string(Place.Block).chosen())
        assertEquals(listOf("tie view at Line kotlin.String"), ties(module))
    }

    @Test
    fun explainListsEveryRendererConsideredAndWhatBecameOfIt() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("text", priority = { 0.5f }))
        module.register(TypeMatch.exactly(Int.serializer()), Place.Line, TestView("number"))
        module.register(TypeMatch.annotated(Multiline::class, TypeMatch.exactly(String.serializer())), Place.Line, TestView("multiline", priority = { 1.5f }))
        module.register(TypeMatch.anything, Place.Line, TestView("json", developer = true, priority = { 0.25f }))
        module.register(TypeMatch.exactly(String.serializer()), Place.Block, TestView<String>("short", priority = { null }))
        module.register(TypeMatch.exactly(String.serializer()), TestView("input", priority = { 1.5f }))
        module.register(TypeMatch.exactly(String.serializer()), TestView("picker", alternative = true, priority = { 0.5f }))
        assertEquals(
            """
            Viewing kotlin.String at Block, remembered under Block:Task.notes:
              at Block:
                short  -     not applicable: priority is null
              at Line, drawn from here:
                multiline  1.5   chosen
                text       0.5   offered
                json       0.25  developer, hidden
                number     -     not applicable: the match failed
            Editing kotlin.String, remembered under Block:Task.notes:
                input   1.5   chosen
                picker  0.5   alternative, offered
            """.trimIndent(),
            module.explain(notes.copy(place = Place.Block)),
        )
    }

    @Test
    fun anAppRendererTyingTheLibrarysWarnsAndAboveTwoWinsSilently() {
        val tied = FormModule().apply {
            defaults()
            register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("shouted"))
        }
        assertEquals(Text.id, tied.viewRenderer(string()).id)
        assertEquals(listOf("tie view at Line kotlin.String"), ties(tied))

        val above = FormModule().apply {
            defaults()
            register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("shouted", priority = { 3f }))
        }
        assertEquals("shouted", above.viewRenderer(string()).id.raw)
        assertEquals(listOf("shouted", Text.id.raw), above.options(string()).map { it.id.raw }, "the library's renderer is still offered")
        assertEquals(emptyList(), ties(above))
    }

    // 5. A remembered choice wins while it is offered.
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

    // 6. Options: the default, the others by priority, alternatives by priority, then developer ones if allowed.
    @Test
    fun optionsListTheDefaultThenTheOthersThenAlternativesThenDeveloperOnesEachByPriority() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("text", priority = { 1f }))
        module.register(TypeMatch.kind(PrimitiveKind.STRING), Place.Line, TestView("words", priority = { 0.5f }))
        module.register(TypeMatch.anything, Place.Line, TestView("json", developer = true, priority = { 0.1f }))
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("shouted", priority = { 3f }))
        module.register(TypeMatch.shape("text") { true }, Place.Line, TestView("chips", alternative = true, priority = { 0.2f }))
        module.register(TypeMatch.shape("text") { true }, Place.Line, TestView("cloud", alternative = true, priority = { 0.9f }))
        assertEquals(listOf("shouted", "text", "words", "cloud", "chips"), string().offered())
        module.offerDeveloperRenderers = true
        assertEquals(listOf("shouted", "text", "words", "cloud", "chips", "json"), string().offered())
    }

    @Test
    fun anUnmatchedTypeWarnsOnceAndGetsTheCatchAll() {
        module.register(TypeMatch.exactly(Int.serializer()), Place.Line, TestView("number"))
        module.register(TypeMatch.anything, Place.Line, TestView("anything"))
        assertEquals("anything", notes.chosen())
        assertEquals("anything", notes.chosen())
        assertEquals(setOf("kotlin.String notes"), module.warned)
    }

    @Test
    fun withNothingRegisteredAValueIsJsonWithOneWarningThatSaysSo() {
        assertEquals(JsonText.id.raw, string().chosen())
        assertEquals(JsonText.id.raw, string(Place.Section).chosen())
        assertEquals(JsonText.id.raw, module.editRenderer(string()).id.raw)
        assertEquals(JsonText.id.raw, string().chosen())
        assertEquals(setOf("view kotlin.String Line", "view kotlin.String Section", "edit kotlin.String"), module.warned)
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
        module.register(TypeMatch.kind(StructureKind.LIST), TestView("listInput"))
        val nullable = RenderContext(String.serializer().nullable, place = Place.Line)
        assertEquals("text", nullable.chosen())
        assertEquals(listOf("optionalTextInput"), module.editOptions(nullable).map { it.id.raw })
        assertEquals(listOf("textInput"), module.editOptions(string()).map { it.id.raw })
        assertEquals(emptyList(), module.editOptions(RenderContext(ListSerializer(String.serializer()).nullable)).map { it.id.raw })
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
        module.register(TypeMatch.shape("has a due date") { "due" in it.elementNames }, Place.Card, TestView("shape", priority = { 2f }))
        assertEquals("shape", virtual.chosen())
        module.register(TypeMatch.exactly(PlacesTask.serializer()), Place.Card, TestView("exactly", priority = { 3f }))
        assertEquals("exactly", virtual.chosen())
    }

    @Test
    fun annotatedMatchesAFieldAnnotationOnARealOrVirtualField() {
        module.register(TypeMatch.exactly(String.serializer()), Place.Line, TestView("text"))
        module.register(TypeMatch.annotated(Multiline::class, TypeMatch.exactly(String.serializer())), Place.Line, TestView("multiline", priority = { 2f }))
        val virtualNotes = virtualTask.fields!!.first { it.name == "notes" }
        val virtualSummary = virtualTask.fields!!.first { it.name == "summary" }
        assertEquals("multiline", notes.chosen())
        assertEquals("multiline", RenderContext(String.serializer(), virtualNotes.serializableAnnotations, place = Place.Line).chosen())
        assertEquals("text", RenderContext(String.serializer(), virtualSummary.serializableAnnotations, place = Place.Line).chosen())
    }

    @Test
    fun annotatedMatchesATypeAnnotationOnARealOrVirtualDescriptor() {
        module.register(TypeMatch.kind(StructureKind.CLASS), Place.Card, TestView("fields"))
        module.register(TypeMatch.annotated(AdminTitleFields::class, TypeMatch.kind(StructureKind.CLASS)), Place.Card, TestView("titled", priority = { 2f }))
        assertEquals("titled", RenderContext(PlacesTask.serializer(), place = Place.Card).chosen())
        assertEquals("titled", RenderContext(virtualTask, place = Place.Card).chosen())
        assertEquals("fields", RenderContext(PlacesFamily.serializer(), place = Place.Card).chosen())
    }

    // The library's own renderers, over a broad sweep of types (those of PlacesDefaultsTest and more), at every place
    // and as editors.

    private fun libraryModule() = FormModule().apply {
        defaults()
        types = listOf(
            TypeInfo(FkTestUser.serializer(), cache = { error("not drawn") }, page = { null }, renderToString = { "" }),
            TypeInfo(FieldsTestRacer.serializer(), cache = { error("not drawn") }, page = { null }, renderToString = { "" }),
        )
    }

    private fun virtual(serializer: KSerializer<*>): KSerializer<Any?> = SerializationRegistry(EmptySerializersModule())
        .apply { registerVirtualDeep(PlacesDrawing.serializer()) }
        .let { VirtualTypeReference(serializer.descriptor.serialName, listOf(), false).serializer(it, mapOf()) }

    @Suppress("UNCHECKED_CAST")
    private val sweep: List<RenderContext<Any?>> = listOf<KSerializer<*>>(
        String.serializer(), String.serializer().nullable, Int.serializer(), Int.serializer().nullable, Long.serializer(),
        Double.serializer(), Boolean.serializer(), Boolean.serializer().nullable, Byte.serializer(), Uuid.serializer(),
        Uuid.serializer().nullable, Instant.serializer(), LocalDate.serializer(), LocalDate.serializer().nullable,
        ServerFile.serializer(), EmailAddress.serializer(), PhoneNumber.serializer(), GeoCoordinate.serializer(),
        Cents.serializer(), Length.serializer(), OngoingLocalDateRange.serializer(), ClosedLocalDateRange.serializer(),
        TimeZone.serializer().nullable, FilterTestLevel.serializer(), FilterTestLevel.serializer().nullable,
        ExportTestStatus.serializer(), SetSerializer(FilterTestLevel.serializer()), SetSerializer(String.serializer()),
        ListSerializer(String.serializer()), ListSerializer(String.serializer()).nullable,
        ListSerializer(FieldsTestRacer.serializer()), SetSerializer(FieldsTestRacer.serializer()),
        MapSerializer(String.serializer(), Int.serializer()), PlacesShape.serializer(), PlacesShape.serializer().nullable,
        virtual(PlacesShape.serializer()), virtual(PlacesCode.serializer()), PlacesDrawing.serializer(),
        Condition.Equal.serializer(String.serializer()), Condition.Equal.serializer(Int.serializer().nullable),
        Condition.serializer(FieldsTestRacer.serializer()), Condition.serializer(String.serializer()),
        Modification.serializer(FieldsTestRacer.serializer()), SortPartSerializer(FieldsTestRacer.serializer()),
        ListSerializer(SortPartSerializer(FieldsTestRacer.serializer())),
        MySealedClassSerializer<PlacesShape>("Shapes", {
            listOf(
                MySealedClassSerializer.Option(PlacesShape.Circle.serializer(), "Circle", priority = 0) { it is PlacesShape.Circle },
                MySealedClassSerializer.Option(PlacesShape.Square.serializer(), "Square", priority = 0) { it is PlacesShape.Square },
            )
        }),
        FieldsTestRacer.serializer(), FieldsTestRacer.serializer().nullable, FieldsTestAddress.serializer(), virtualTask,
        kotlinx.serialization.ContextualSerializer(Any::class),
    ).map { RenderContext(it as KSerializer<Any?>) } + listOf(
        RenderContext(String.serializer(), PlacesTask.notes.serializableAnnotations),
        RenderContext(Uuid.serializer(), RefTestTeam.captain.serializableAnnotations),
        RenderContext(Uuid.serializer().nullable, ExportTestRacer.club.serializableAnnotations),
        RenderContext(RefTestTeam.members.serializer, RefTestTeam.members.serializableAnnotations),
    ).map { it as RenderContext<Any?> }

    // What each context in the sweep is drawn with at every place, and edited with.
    private fun FormModule.drawnSweep(): List<String> = sweep.flatMap { context ->
        Place.entries.map { place -> viewRenderer(context.notNull().copy(place = place)).id.raw } + editRenderer(context).id.raw
    }

    @Test
    fun theLibraryNeverTiesWithItself() {
        val module = libraryModule()
        module.drawnSweep()
        sweep.forEach { module.options(it.notNull()); module.editOptions(it) }
        assertEquals(emptyList(), ties(module))
    }

    @Test
    fun theLibrarysRegistrationOrderChangesNoDefault() {
        val expected = libraryModule().drawnSweep()
        for (seed in 0 until 5) {
            val shuffled = libraryModule().apply {
                viewRegistrations.values.forEach { it.shuffle(Random(seed)) }
                editRegistrations.shuffle(Random(seed))
            }
            assertEquals(expected, shuffled.drawnSweep(), "seed $seed")
        }
        assertTrue(expected.size > 400)
    }
}
