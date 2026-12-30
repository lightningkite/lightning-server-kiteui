package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.lte
import com.lightningkite.services.database.updateRestrictions
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class JsonRecordRenderingTest {
    // By its path: a search matches single lines, and the JSON is many.
    private val jsonBox = "0/0"
    private val saved = FieldsTestRacer(bib = 7, name = "Ann", club = "Striders")
    private val draft = Draft(Signal(saved))
    private val racer = draft.validated()
    private val record = RenderContext(FieldsTestRacer.serializer(), place = Place.Detail)

    private fun module(developer: Boolean = true, permissions: ModelPermissions<FieldsTestRacer> = ModelPermissions.allowAll()) = FormModule().apply {
        defaults()
        offerDeveloperRenderers = developer
        types = listOf(
            TypeInfo(
                FieldsTestRacer.serializer(),
                cache = { error("cache not exercised") },
                page = { null },
                renderToString = { "" },
                permissions = { permissions },
            ),
        )
    }

    private fun jsonModule(permissions: ModelPermissions<FieldsTestRacer> = ModelPermissions.allowAll()) = module(permissions = permissions).apply {
        remembered = Signal(mapOf(choiceKey(record) to JsonTextRenderer.id))
    }

    @Test
    fun aRecordsPageOffersJsonToDevelopersOnly() {
        assertEquals(listOf("fields", "json"), module(developer = true).options(record).map { it.id.raw })
        assertEquals(listOf("fields", "json"), module(developer = true).editOptions(record).map { it.id.raw })
        assertEquals(listOf("fields"), module(developer = false).options(record).map { it.id.raw })
        assertEquals(listOf("fields"), module(developer = false).editOptions(record).map { it.id.raw })
    }

    @Test
    fun jsonIsOfferedBesideAnAppsOwnRecordPage() {
        val own = RendererMatch<Any?>(requireKinds = setOf(StructureKind.CLASS))
        fun options(developer: Boolean) = module(developer).apply { register(own, Place.Detail, FieldsRenderer(developer = false)) }.options(record)
        assertEquals(listOf("fields", "json"), options(developer = true).map { it.id.raw })
        assertEquals(listOf("fields"), options(developer = false).map { it.id.raw })
    }

    @Test
    fun oneChoiceCoversReadingAndEditing() {
        val module = jsonModule()
        uiTest(content = {}) {
            assertEquals("json", module.chosen(record).awaitOnce().id.raw)
            assertEquals("json", module.chosenEditor(record).awaitOnce().id.raw)
        }
    }

    @Test
    fun invalidJsonIsKeptAndReportedUntilItIsFixed() {
        uiTest(content = { jsonModule().form(record, racer)() }) {
            setValue(jsonBox, "{ \"name\": ")
            waitFor(description = "the invalid JSON to be reported") { racer.issues.awaitOnce().isNotEmpty() }
            assertTrue("{ \"name\": " in snapshot(), snapshot())
            assertEquals(1, racer.issues.awaitOnce().single().description.lines().size)
            assertEquals(saved, draft.awaitOnce())

            setValue(jsonBox, withDefaults.encodeToString(FieldsTestRacer.serializer(), saved.copy(name = "Bea")))
            waitFor(description = "the issue to go") { racer.issues.awaitOnce().isEmpty() }
            assertEquals(saved.copy(name = "Bea"), draft.awaitOnce())
        }
    }

    @Test
    fun aMisspelledFieldIsReportedRatherThanDropped() {
        uiTest(content = { jsonModule().form(record, racer)() }) {
            setValue(jsonBox, """{ "nmae": "Bea" }""")
            waitFor(description = "the misspelling to be reported") { racer.issues.awaitOnce().any { "nmae" in it.description } }
        }
    }

    @Test
    fun whatTheFieldsWouldRefuseIsReported() {
        val permissions = ModelPermissions.allowAll<FieldsTestRacer>()
            .copy(updateRestrictions = updateRestrictions { it.bib.mustBe { it lte 100 } })
        uiTest(content = { jsonModule(permissions).form(record, racer)() }) {
            val changed = saved.copy(_id = Uuid.random(), club = "Dashers", name = "x".repeat(26), bib = 200)
            setValue(jsonBox, withDefaults.encodeToString(FieldsTestRacer.serializer(), changed))
            waitForText("bib: Must be")
            val issues = racer.issues.awaitOnce().flatMap { it.description.lines() }
            assertEquals(
                listOf("_id can't be changed", "club can't be changed", "name: 26 of 20 characters: 6 too many"),
                issues.take(3),
            )
            assertEquals(4, issues.size, issues.toString())
            assertTrue(issues.last().startsWith("bib: Must be"), issues.toString())
        }
    }

    @Test
    fun whatWasAlreadyInvalidBlocksNothing() {
        val invalid = Draft(Signal(saved.copy(name = "x".repeat(26)))).validated()
        uiTest(content = { jsonModule().form(record, invalid)() }) {
            setValue(jsonBox, withDefaults.encodeToString(FieldsTestRacer.serializer(), saved.copy(name = "x".repeat(26), bib = 8)))
            waitFor(description = "the bib to change") { invalid.awaitOnce().bib == 8 }
            assertEquals(emptyList(), invalid.issues.awaitOnce())
        }
    }
}

private val withDefaults = Json { encodeDefaults = true }
