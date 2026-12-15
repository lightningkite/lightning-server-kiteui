@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.rem
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.SerializationRegistry
import com.lightningkite.services.database.VirtualTypeReference
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.modules.EmptySerializersModule
import kotlin.test.Test
import kotlin.jvm.JvmInline
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.assertNull

@Serializable
sealed class PlacesShape {
    @Serializable @SerialName("Circle") data class Circle(val radius: Int = 0) : PlacesShape()
    @Serializable @SerialName("Square") data class Square(val side: Int = 0) : PlacesShape()
}

@Serializable
@JvmInline
value class PlacesCode(val raw: String)

@Serializable
data class PlacesDrawing(val shape: PlacesShape = PlacesShape.Circle(), val code: PlacesCode = PlacesCode(""))

class PlacesDefaultsTest {
    private val module = FormModule().apply { defaults() }

    @Test
    fun textIsAsWideAsItsMaxLengthAndOfNoKnownLengthHasNoWidth() {
        assertNull(module.width(RenderContext(String.serializer())))
        // Its input holds the whole limit, 20 characters (it was a quarter of it, which cut a long name off).
        assertEquals(inputWidthFor(20), module.width(RenderContext(String.serializer(), FieldsTestRacer.name.serializableAnnotations)))
    }

    // The admin resolves each type a server's schema names through a registry, which hands back the real serializer
    // even for an old alias, so the form only ever sees the current serial name.
    @Test
    fun theTypesAServerSchemaNamesAreEditedByTheirRenderers() {
        val registry = SerializationRegistry(EmptySerializersModule()).apply { register(ServerFile.serializer()) }
        val expected = mapOf(
            "kotlin.uuid.Uuid" to "uuid",
            "kotlin.time.Instant" to "date-time",
            "kotlinx.datetime.LocalDate" to "date",
            "com.lightningkite.services.data.Length" to "length",
            "com.lightningkite.Length" to "length",
            "com.lightningkite.services.data.EmailAddress" to "email",
            "com.lightningkite.EmailAddress" to "email",
            "com.lightningkite.services.files.ServerFile" to "upload",
        )
        val chosen = expected.mapValues { (name, _) ->
            val serializer = VirtualTypeReference(name, listOf(), false).serializer(registry, mapOf())
            module.editRenderer(RenderContext(serializer))?.id?.raw
        }
        assertEquals(expected, chosen)
        assertNull(registry["com.lightningkite.Uuid", arrayOf()], "no registry knows the old Uuid name, so no schema can use it")
    }

    private fun virtual(serializer: KSerializer<*>): KSerializer<Any?> = SerializationRegistry(EmptySerializersModule())
        .apply { registerVirtualDeep(PlacesDrawing.serializer()) }
        .let { VirtualTypeReference(serializer.descriptor.serialName, listOf(), false).serializer(it, mapOf()) }

    @Test
    fun aSealedClassRealOrVirtualIsDrawnAsOptions() {
        assertSame<Any?>(SealedOptionsRenderer, module.editRenderer(RenderContext(PlacesShape.serializer())))
        assertSame<Any?>(SealedOptionsRenderer, module.viewRenderer(RenderContext(PlacesShape.serializer(), place = Place.Line)))
        assertSame<Any?>(VirtualSealedOptionsRenderer, module.editRenderer(RenderContext(virtual(PlacesShape.serializer()))))
        assertSame<Any?>(VirtualSealedOptionsRenderer, module.viewRenderer(RenderContext(virtual(PlacesShape.serializer()), place = Place.Line)))
        assertTrue(module.warned.isEmpty(), module.warned.toString())
    }

    // A wrapping serializer forwards its descriptor, inline flag included, to what it wraps, so it is told apart by its
    // descriptor's class; a server's value class arrives as an alias of what it wraps, so it is never inline here.
    @Test
    fun aWrapperIsDrawnAsWhatItWrapsWithoutAWarning() {
        val equal = RenderContext(Condition.Equal.serializer(String.serializer()))
        assertSame<Any?>(WrappedRenderer, module.editRenderer(equal))
        assertSame<Any?>(WrappedRenderer, module.viewRenderer(equal.copy(place = Place.Line)))
        val numberWidth = module.width(RenderContext(Int.serializer()))
        assertTrue(numberWidth != null && module.width(RenderContext(Condition.Equal.serializer(Int.serializer()))) == numberWidth, "a wrapper is as wide as what it wraps")
        val code = virtual(PlacesCode.serializer())
        assertEquals(false, code.descriptor.isInline)
        assertEquals("text", module.editRenderer(RenderContext(code))?.id?.raw)
        assertTrue(module.warned.isEmpty(), module.warned.toString())
    }

    @Test
    fun aSortPartPicksAFieldAndDirection() {
        val sort = RenderContext(com.lightningkite.services.database.SortPartSerializer(FieldsTestRacer.serializer()))
        assertSame<Any?>(SortChoiceRenderer, module.editRenderer(sort))
        assertSame<Any?>(SortChoiceRenderer, module.viewRenderer(sort.copy(place = Place.Line)))
    }

    @Test
    fun aModificationIsFilledInAPartAtATime() {
        val modification = RenderContext(com.lightningkite.services.database.Modification.serializer(FieldsTestRacer.serializer()))
        assertSame<Any?>(ModificationFillInRenderer, module.editRenderer(modification))
        assertSame<Any?>(ModificationFillInRenderer, module.viewRenderer(modification))
    }

    @Test
    fun aConditionReadsAsASentence() {
        val onRecord = RenderContext(Condition.serializer(FieldsTestRacer.serializer()))
        val onText = RenderContext(Condition.serializer(String.serializer()))
        for (place in listOf(Place.Line, Place.Block)) {
            assertSame<Any?>(ConditionSentenceViewRenderer, module.viewRenderer(onRecord.copy(place = place)))
            assertSame<Any?>(ConditionSentenceViewRenderer, module.viewRenderer(onText.copy(place = place)))
        }
        assertEquals(listOf("sentence", "condition-fill-in"), module.options(onText).map { it.id.raw })
    }

    private fun <T> RenderContext<T>.viewedAt(place: Place) = module.viewRenderer(copy(place = place))

    @Test
    fun aListIsCountedInALineAndListedElsewhereWithChipsOffered() {
        val tags = RenderContext(ListSerializer(String.serializer()))
        assertSame<Any?>(ItemCountViewRenderer, tags.viewedAt(Place.Line))
        assertSame<Any?>(ListCardsRenderer, tags.viewedAt(Place.Block))
        assertEquals(listOf("list", "chips"), module.editOptions(tags).map { it.id.raw })
    }

    // The admin's sort menu.
    @Test
    fun aListOfSortPartsIsChipsByDefault() {
        val sort = RenderContext(ListSerializer(com.lightningkite.services.database.SortPartSerializer(FieldsTestRacer.serializer())))
        assertEquals(listOf("chips", "list"), module.editOptions(sort).map { it.id.raw })
        assertEquals("chips", sort.viewedAt(Place.Block)?.id?.raw)
    }

    // Its descriptor is a CLASS, as a record's is, so the record's fields must not outrank it.
    @Test
    fun aMySealedClassIsOptionsNotFields() {
        val shapes = com.lightningkite.services.database.MySealedClassSerializer<PlacesShape>("Shapes", {
            listOf(
                com.lightningkite.services.database.MySealedClassSerializer.Option(PlacesShape.Circle.serializer(), "Circle", priority = 0) { it is PlacesShape.Circle },
                com.lightningkite.services.database.MySealedClassSerializer.Option(PlacesShape.Square.serializer(), "Square", priority = 0) { it is PlacesShape.Square },
            )
        })
        val context = RenderContext(shapes)
        assertSame<Any?>(MySealedOptionsRenderer, module.editRenderer(context))
        assertSame<Any?>(MySealedOptionsRenderer, context.viewedAt(Place.Block))
        assertTrue(module.editOptions(context).none { it is FieldsRenderer }, module.editOptions(context).toString())
    }

    @Test
    fun aColumnDrawsByTheRendererItNamesOnlyWhileThatIsOffered() {
        assertEquals("text", ColumnInfo(FieldsTestRacer.name).viewRenderer(module).id.raw)
        val json = ColumnInfo(FieldsTestRacer.name, RendererId("json"))
        assertEquals("json", json.viewRenderer(module.copy().apply { offerDeveloperRenderers = true }).id.raw)
        assertEquals("text", json.viewRenderer(module).id.raw, "a developer renderer is offered only to developers")
        assertEquals("text", ColumnInfo(FieldsTestRacer.name, RendererId("gone")).viewRenderer(module).id.raw)
    }

    @Test
    fun recordsInASectionOrOnAPageAreATableWithAListOffered() {
        val racers = RenderContext(ListSerializer(FieldsTestRacer.serializer()))
        assertSame<Any?>(TableViewRenderer, racers.viewedAt(Place.Section))
        assertSame<Any?>(TableViewRenderer, racers.viewedAt(Place.Page))
        assertEquals(listOf("table", "list"), module.options(racers.copy(place = Place.Page)).map { it.id.raw })
        val developer = module.copy().apply { offerDeveloperRenderers = true }
        assertEquals(listOf("table", "list", "csv"), developer.options(racers.copy(place = Place.Section)).map { it.id.raw })
    }

    @Test
    fun aTypeNothingElseMatchesIsJsonWithAWarning() {
        val unknown = RenderContext(kotlinx.serialization.ContextualSerializer(Any::class))
        assertSame<Any?>(JsonTextRenderer, module.editRenderer(unknown))
        assertSame<Any?>(JsonTextRenderer, unknown.viewedAt(Place.Line))
        assertTrue(module.warned.isNotEmpty())
    }

    @Test
    fun aSetOfRecordsIsATableEditedAsASet() {
        val racers = RenderContext(SetSerializer(FieldsTestRacer.serializer()))
        assertSame<Any?>(TableViewRenderer, racers.viewedAt(Place.Block))
        assertSame<Any?>(SetCardsRenderer, module.editRenderer(racers))
        assertSame<Any?>(SetCardsRenderer, RenderContext(SetSerializer(String.serializer())).viewedAt(Place.Block))
    }

    @Test
    fun aSetOfEnumsIsTickedAndAnyOtherSetIsASetNotAList() {
        val levels = RenderContext(SetSerializer(FilterTestLevel.serializer()))
        assertSame<Any?>(EnumCheckboxesRenderer, module.editRenderer(levels))
        assertSame<Any?>(EnumCheckboxesRenderer, levels.viewedAt(Place.Line))
        assertSame<Any?>(EnumCheckboxesRenderer, levels.viewedAt(Place.Block))
        val names = RenderContext(SetSerializer(String.serializer()))
        assertSame<Any?>(SetCardsRenderer, module.editRenderer(names))
        assertTrue(module.editOptions(names).none { it == ListCardsRenderer || it is HorizontalChipsRenderer }, "a list editor would turn the set into a list")
    }

    @Test
    fun aMapListsItsEntries() {
        val map = RenderContext(MapSerializer(String.serializer(), Int.serializer()))
        assertSame<Any?>(EntryCountViewRenderer, map.viewedAt(Place.Line))
        assertSame<Any?>(MapEntriesRenderer, map.viewedAt(Place.Block))
        assertSame<Any?>(MapEntriesRenderer, module.editRenderer(map))
    }

    @Test
    fun aListOfRecordsIsATableEditedAsAListWithCsvForDevelopers() {
        val racers = RenderContext(ListSerializer(FieldsTestRacer.serializer()))
        assertSame<Any?>(TableViewRenderer, racers.viewedAt(Place.Block))
        assertSame<Any?>(ListCardsRenderer, module.editRenderer(racers))
        assertTrue(module.options(racers).none { it == CsvRenderer } && module.editOptions(racers).none { it == CsvRenderer })
        val developer = module.copy().apply { offerDeveloperRenderers = true }
        assertTrue(developer.options(racers).any { it == CsvRenderer } && developer.editOptions(racers).any { it == CsvRenderer })
    }
}
