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
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("line"))
        module.register(RendererMatch.type(String.serializer()), Place.Section, TestView("section"))
        assertEquals(
            mapOf(
                Place.Line to "line", Place.Block to "line", Place.Title to "line", Place.Card to "line",
                Place.Detail to "line", Place.Section to "section", Place.Page to "section",
            ),
            Place.entries.associateWith { string(it).chosen() },
        )
        module.register(RendererMatch.type(String.serializer()), Place.Block, TestView("block"))
        assertEquals("block", string(Place.Detail).chosen())
        assertEquals("line", string(Place.Title).chosen())
    }

    @Test
    fun aPlaceWithOnlyACatchAllFallsBackToASpecificRenderer() {
        module.register(RendererMatch<String>(), Place.Block, TestView("json", developer = true))
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("text"))
        assertEquals("text", string(Place.Block).chosen())
    }

    // 1. Candidates are the registrations whose match accepts the context and whose `within` is satisfied.
    @Test
    fun withinMakesACandidateOnlyInsideItsEnclosure() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("plain"))
        module.register(RendererMatch.type(String.serializer(), priority = 2.0), Place.Line, TestView("inCard"), within = Enclosure(Place.Card))
        module.register(RendererMatch.type(String.serializer(), priority = 2.0), Place.Line, TestView("onBoard"), within = Enclosure(Place.Page, RendererId("board")))

        assertEquals("plain", string().chosen())
        assertEquals("inCard", string(enclosing = listOf(Enclosure(Place.Page, RendererId("table")), Enclosure(Place.Card))).chosen())
        assertEquals("plain", string(enclosing = listOf(Enclosure(Place.Page, RendererId("table")))).chosen())
        assertEquals("onBoard", string(enclosing = listOf(Enclosure(Place.Page, RendererId("board")))).chosen())
    }

    @Test
    fun aFailingOtherConditionRemovesACandidate() {
        module.register(RendererMatch<String>(requireKinds = setOf(PrimitiveKind.STRING)), Place.Line, TestView("plain"))
        module.register(
            RendererMatch.type(String.serializer(), priority = 2.0).copy(requireOther = { context, _ -> context.place == Place.Block }),
            Place.Line,
            TestView("short"),
        )
        assertEquals("plain", string().chosen())
        assertEquals(listOf("plain"), string().offered())
        assertEquals(emptyList(), ties(module))
    }

    @Test
    fun aRendererRegisteredAtTwoPrioritiesChangesTheDefaultBetweenContexts() {
        val long = TestView<String>("long")
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("text"))
        module.register(RendererMatch.type(String.serializer()).copy(requireAnnotations = setOf(Multiline::class), priority = 2.0), Place.Line, long)
        module.register(RendererMatch.type(String.serializer(), priority = 0.5), Place.Line, long)
        assertEquals("text", string().chosen())
        assertEquals(listOf("text", "long"), string().offered())
        assertEquals("long", notes.chosen())
        assertEquals(listOf("long", "text"), notes.offered())
    }

    // 2. Developer renderers are left out unless allowed, except where nothing else applies.
    @Test
    fun developerRenderersAreOfferedOnlyWhenAllowed() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("plain"))
        module.register(RendererMatch.type(String.serializer(), priority = 2.0), Place.Line, TestView("developer", developer = true))
        assertEquals(listOf("plain"), string().offered())
        module.offerDeveloperRenderers = true
        assertEquals(listOf("plain", "developer"), string().offered())
        assertEquals("plain", string().chosen())
    }

    @Test
    fun aDeveloperRendererIsTheDefaultOnlyWhereNothingElseApplies() {
        module.register(RendererMatch<String>(priority = 0.1), Place.Line, TestView("json", developer = true))
        module.register(RendererMatch.type(String.serializer(), priority = 0.5), Place.Line, TestView("hex", developer = true))
        assertEquals("hex", string().chosen())
        assertEquals(listOf("hex", "json"), string().offered())
        module.register(RendererMatch.type(String.serializer(), priority = 0.3), Place.Line, TestView("calendar"))
        assertEquals("calendar", string().chosen())
        assertEquals(listOf("calendar"), string().offered())
    }

    // 3. The default is the highest priority that isn't a developer renderer.
    @Test
    fun theHighestPriorityIsTheDefaultWhateverTheRegistrationOrder() {
        val registrations = listOf(
            RendererMatch(specificField = PlacesTask.notes, priority = 0.3) to TestView<String>("field"),
            RendererMatch.type(String.serializer()).copy(requireAnnotations = setOf(Multiline::class), priority = 1.5) to TestView("annotated"),
            RendererMatch.type(String.serializer(), priority = 2.5) to TestView("exactly"),
            RendererMatch<String>(requireKinds = setOf(PrimitiveKind.STRING), priority = 0.7) to TestView("kind"),
        )
        for (seed in 0 until 5) {
            val module = FormModule()
            for ((match, renderer) in registrations.shuffled(Random(seed))) module.register(match, Place.Line, renderer)
            assertEquals(listOf("exactly", "annotated", "kind", "field"), module.options(notes).map { it.id.raw })
        }
    }

    @Test
    fun aDeveloperRendererIsNeverTheDefaultWhileAnythingElseApplies() {
        module.register(RendererMatch<String>(requireKinds = setOf(PrimitiveKind.STRING), priority = 0.1), Place.Line, TestView("plain"))
        module.register(RendererMatch.type(String.serializer(), priority = 5.0), Place.Line, TestView("developer", developer = true))
        assertEquals("plain", string().chosen())
    }

    @Test
    fun whereOnlyLowPrioritiesApplyTheHighestIsDrawn() {
        module.register(RendererMatch.type(String.serializer(), priority = 0.3), Place.Line, TestView("calendar"))
        module.register(RendererMatch.type(String.serializer(), priority = 0.4), Place.Line, TestView("board"))
        module.register(RendererMatch.type(String.serializer(), priority = 0.3), TestView("picker"))
        assertEquals("board", string().chosen())
        assertEquals(listOf("board", "calendar"), string().offered())
        assertEquals("picker", module.editRenderer(string()).id.raw)
        assertEquals(emptySet(), module.warned)
    }

    // 4. A tie at the top warns once and uses the renderer registered first.
    @Test
    fun aTieAtTheTopWarnsOnceAndUsesTheFirstRegistered() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("first"))
        module.register(RendererMatch<String>(requireKinds = setOf(PrimitiveKind.STRING)), Place.Line, TestView("second"))
        module.register(RendererMatch.type(String.serializer(), priority = 0.5), Place.Line, TestView("lower"))
        assertEquals("first", string().chosen())
        assertEquals("first", string(Place.Block).chosen())
        assertEquals(listOf("tie view at Line kotlin.String"), ties(module))
    }

    @Test
    fun explainListsEveryRendererConsideredItsConditionsAndWhatBecameOfIt() {
        module.register(RendererMatch.type(String.serializer(), priority = 0.5), Place.Line, TestView("text"))
        module.register(RendererMatch.type(Int.serializer()), Place.Line, TestView("number"))
        module.register(RendererMatch.type(String.serializer()).copy(requireAnnotations = setOf(Multiline::class), priority = 1.5), Place.Line, TestView("multiline"))
        module.register(RendererMatch<String>(priority = 0.25), Place.Line, TestView("json", developer = true))
        module.register(RendererMatch.type(String.serializer()).copy(requireOther = { _, _ -> false }), Place.Block, TestView("short"))
        module.register(RendererMatch.type(String.serializer(), priority = 1.5), TestView("input"))
        module.register(RendererMatch.type(String.serializer(), priority = 0.4), TestView("picker"))
        assertEquals(
            """
            Viewing kotlin.String at Block, remembered under Block:Task.notes:
              at Block:
                short  1.0  not applicable: the match failed  when kotlin.String, not nullable, other
              at Line, drawn from here:
                multiline  1.5   chosen                            when annotated @Multiline, kotlin.String, not nullable
                text       0.5   offered                           when kotlin.String, not nullable
                json       0.25  developer, hidden                 when anything
                number     1.0   not applicable: the match failed  when kotlin.Int, not nullable
            Editing kotlin.String, remembered under Block:Task.notes:
                input   1.5  chosen   when kotlin.String, not nullable
                picker  0.4  offered  when kotlin.String, not nullable
            """.trimIndent(),
            module.explain(notes.copy(place = Place.Block)),
        )
    }

    @Test
    fun anAppRegistrationTyingTheLibrarysWarnsAndAboveTwoWinsSilently() {
        val tied = FormModule().apply {
            defaults()
            register(RendererMatch.type(String.serializer()), Place.Line, TestView("shouted"))
        }
        assertEquals(TextViewRenderer.id, tied.viewRenderer(string()).id)
        assertEquals(listOf("tie view at Line kotlin.String"), ties(tied))

        val above = FormModule().apply {
            defaults()
            register(RendererMatch.type(String.serializer(), priority = 3.0), Place.Line, TestView("shouted"))
        }
        assertEquals("shouted", above.viewRenderer(string()).id.raw)
        assertEquals(listOf("shouted", TextViewRenderer.id.raw), above.options(string()).map { it.id.raw }, "the library's renderer is still offered")
        assertEquals(emptyList(), ties(above))
    }

    // 5. A remembered choice wins while it is offered.
    @Test
    fun aRememberedChoiceWinsWhileItIsOffered() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("plain"))
        module.register(RendererMatch.type(String.serializer(), priority = 0.3), Place.Line, TestView("other"))
        module.remembered = Signal(mapOf(module.choiceKey(string()) to RendererId("other")))
        assertEquals("other", string().chosen())
    }

    @Test
    fun aStaleRememberedChoiceIsIgnored() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("plain"))
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("developer", developer = true))
        module.remembered = Signal(mapOf(module.choiceKey(string()) to RendererId("removed")))
        assertEquals("plain", string().chosen())
        module.remembered = Signal(mapOf(module.choiceKey(string()) to RendererId("developer")))
        assertEquals("plain", string().chosen(), "a developer renderer that isn't offered can't be chosen")
    }

    // 6. Options: the default, the others by priority, then developer ones if allowed.
    @Test
    fun optionsListTheDefaultThenTheOthersThenDeveloperOnesEachByPriority() {
        module.register(RendererMatch.type(String.serializer(), priority = 1.0), Place.Line, TestView("text"))
        module.register(RendererMatch<String>(requireKinds = setOf(PrimitiveKind.STRING), priority = 0.5), Place.Line, TestView("words"))
        module.register(RendererMatch<String>(priority = 0.1), Place.Line, TestView("json", developer = true))
        module.register(RendererMatch.type(String.serializer(), priority = 3.0), Place.Line, TestView("shouted"))
        module.register(RendererMatch<String>(requireKinds = setOf(PrimitiveKind.STRING), priority = 0.2), Place.Line, TestView("chips"))
        module.register(RendererMatch<String>(requireKinds = setOf(PrimitiveKind.STRING), priority = 0.4), Place.Line, TestView("cloud"))
        assertEquals(listOf("shouted", "text", "words", "cloud", "chips"), string().offered())
        module.offerDeveloperRenderers = true
        assertEquals(listOf("shouted", "text", "words", "cloud", "chips", "json"), string().offered())
    }

    @Test
    fun anUnmatchedTypeWarnsOnceAndGetsTheCatchAll() {
        module.register(RendererMatch.type(Int.serializer()), Place.Line, TestView("number"))
        module.register(RendererMatch<String>(), Place.Line, TestView("anything"))
        assertEquals("anything", notes.chosen())
        assertEquals("anything", notes.chosen())
        assertEquals(setOf("kotlin.String notes"), module.warned)
    }

    @Test
    fun withNothingRegisteredAValueIsJsonWithOneWarningThatSaysSo() {
        assertEquals(JsonTextRenderer.id.raw, string().chosen())
        assertEquals(JsonTextRenderer.id.raw, string(Place.Section).chosen())
        assertEquals(JsonTextRenderer.id.raw, module.editRenderer(string()).id.raw)
        assertEquals(JsonTextRenderer.id.raw, string().chosen())
        assertEquals(setOf("view kotlin.String Line", "view kotlin.String Section", "edit kotlin.String"), module.warned)
    }

    @Test
    fun aSectionWithNothingOfItsOwnReadsAsABlock() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("line"))
        module.register(RendererMatch.type(String.serializer()), Place.Block, TestView("block"))
        assertEquals("block", string(Place.Section).chosen())
        assertEquals("block", string(Place.Page).chosen())
    }

    @Test
    fun aNullableTypeMatchesTheSameViewRegistrationsButNotTheSameEditors() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("text"))
        module.register(RendererMatch.type(String.serializer()), TestView("textInput"))
        module.register(RendererMatch.type(String.serializer().nullable), TestView("optionalTextInput"))
        module.register(RendererMatch<Any?>(requireKinds = setOf(StructureKind.LIST), requireNullable = false), TestView("listInput"))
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
    fun aVirtualDescriptorMatchesKindOtherAndType() {
        val virtual = RenderContext(virtualTask, place = Place.Card)
        module.register(RendererMatch<Any?>(requireKinds = setOf(StructureKind.CLASS)), Place.Card, TestView("kind"))
        assertEquals("kind", virtual.chosen())
        module.register(
            RendererMatch<Any?>(requireOther = { context, _ -> "due" in context.serializer.descriptor.elementNames }, priority = 2.0),
            Place.Card,
            TestView("other"),
        )
        assertEquals("other", virtual.chosen())
        module.register(RendererMatch.type(PlacesTask.serializer(), priority = 3.0), Place.Card, TestView("type"))
        assertEquals("type", virtual.chosen())
    }

    @Test
    fun annotatedMatchesAFieldAnnotationOnARealOrVirtualField() {
        module.register(RendererMatch.type(String.serializer()), Place.Line, TestView("text"))
        module.register(RendererMatch.type(String.serializer()).copy(requireAnnotations = setOf(Multiline::class), priority = 2.0), Place.Line, TestView("multiline"))
        val virtualNotes = virtualTask.fields!!.first { it.name == "notes" }
        val virtualSummary = virtualTask.fields!!.first { it.name == "summary" }
        assertEquals("multiline", notes.chosen())
        assertEquals("multiline", RenderContext(String.serializer(), virtualNotes.serializableAnnotations, place = Place.Line).chosen())
        assertEquals("text", RenderContext(String.serializer(), virtualSummary.serializableAnnotations, place = Place.Line).chosen())
    }

    @Test
    fun annotatedMatchesATypeAnnotationOnARealOrVirtualDescriptor() {
        module.register(RendererMatch<Any?>(requireKinds = setOf(StructureKind.CLASS)), Place.Card, TestView("fields"))
        module.register(RendererMatch<Any?>(requireKinds = setOf(StructureKind.CLASS), requireAnnotations = setOf(AdminTitleFields::class), priority = 2.0), Place.Card, TestView("titled"))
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
