package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.ElementContext
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.TextInput
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.kiteui.views.direct.textInput
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.reactive.lensing.validation.MutableValidated
import kotlinx.serialization.builtins.serializer
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.Mask
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.validation.AnnotationValidators
import com.lightningkite.services.data.MaxLength
import com.lightningkite.services.database.neq
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.updateRestrictions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ValidationRenderingTest {
    private val tooLong = "A name far too long to fit"
    private val saved = Signal(FieldsTestRacer(bib = 7, name = tooLong, address = FieldsTestAddress(city = "Provo")))
    private val draft = Draft(saved)
    private val racer = draft.validated()
    private lateinit var submitAttempted: Signal<Boolean>

    /** Names of the String fields whose editors were built, in order. */
    private val editorsBuilt = mutableListOf<String>()

    private fun module(permissions: ModelPermissions<FieldsTestRacer> = ModelPermissions.allowAll()) = FormModule().apply {
        defaults()
        register(RendererMatch.type(String.serializer(), priority = 3.0), object : EditRenderer<String> {
            override val id = RendererId("counted-text")
            override val name = "Counted text"
            override val intent = "Text, noting each editor built."

            context(module: FormModule)
            override fun ElementWriter.CanAddTheme.edit(context: RenderContext<String>, value: MutableValidated<String>) {
                editorsBuilt += context.location!!.path.fields.last().name
                val writer = this
                with(TextInputEditRenderer) { writer.edit(context, value) }
            }
        })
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

    private fun ElementWriter.form(module: FormModule) = col {
        submitAttempted = context.submitAttempted
        with(module) {
            fieldForm(racer, FieldsTestRacer.name)
            fieldForm(racer, FieldsTestRacer.address.notNull.city)
            fieldForm(racer, FieldsTestRacer.bib)
        }
    }

    @Test
    fun anIssueShowsUnderItsFieldOnceSubmittedAndGoesWhenFixed() = uiTest(content = { form(module()) }) {
        val input = assertNotNull(findWithAction(tooLong, "setValue"), snapshot())
        assertTrue(!snapshot().contains("characters:"), "no issue before a submit attempt:\n${snapshot()}")

        submitAttempted.value = true
        waitForText("characters:")
        val snapshot = snapshot()
        assertTrue(snapshot.indexOf("characters:") in snapshot.indexOf(tooLong)..snapshot.indexOf("\"City\""), "the issue is under the name:\n$snapshot")
        assertEquals(1, Regex("characters:|Must be from").findAll(snapshot).count(), "other fields have none:\n$snapshot")
        assertEquals(listOf("Name: 26 of 20 characters: 6 too many"), racer.issues.awaitOnce().map { it.description })

        setValue(input.path, "Ann")
        waitFor(description = "the issue to go") { !snapshot().contains("characters:") }
        assertEquals(emptyList(), racer.issues.awaitOnce())
    }

    @Test
    fun theRecordsIssuesAreNamedByTheirFieldsAndEachIsShownByItsField() {
        lateinit var formContext: ElementContext
        uiTest(content = {
            col {
                formContext = context
                submitAttempted = context.submitAttempted
                with(module()) {
                    fieldForm(racer, FieldsTestRacer.name)
                    fieldForm(racer, FieldsTestRacer.address)
                }
            }
        }) {
            setValue(findWithAction("Provo", "setValue")!!.path, "A city with a long name")
            submitAttempted.value = true
            waitForText("23 of 20 characters")
            val issues = racer.issues.awaitOnce()
            assertEquals(
                setOf("Name: 26 of 20 characters: 6 too many", "Address, City: 23 of 20 characters: 3 too many"),
                issues.map { it.description }.toSet(),
            )
            issues.forEach { assertNotNull(formContext.elementShowing(it), "${it.description} has its field") }

            setValue(findWithAction(tooLong, "setValue")!!.path, "Ann")
            waitFor(description = "the name's issue to go") { !snapshot().contains("26 of 20") }
            assertEquals(listOf("Address, City: 23 of 20 characters: 3 too many"), racer.issues.awaitOnce().map { it.description })
        }
    }

    @Test
    fun aListItemsProblemIsNamedByItsPlace() {
        val team = Signal(ValidationTestRoster(listOf(ValidationTestMember("Ann"), ValidationTestMember("x".repeat(12))))).validated()
        uiTest(content = {
            col {
                submitAttempted = context.submitAttempted
                with(module()) { fieldForm(team, ValidationTestRoster.members) }
            }
        }) {
            submitAttempted.value = true
            waitForText("12 of 10 characters")
            assertEquals(listOf("Members, Item 2, Name: 12 of 10 characters: 2 too many"), team.issues.awaitOnce().map { it.description })
        }
    }

    @Test
    fun anInvalidFieldsEditorIsTintedOnceSubmitted() {
        lateinit var input: TextInput
        val module = module().apply {
            register(RendererMatch.type(String.serializer(), priority = 4.0), object : EditRenderer<String> {
                override val id = RendererId("kept-text")
                override val name = "Kept text"
                override val intent = "Text, keeping its input to look at."

                context(module: FormModule)
                override fun ElementWriter.CanAddTheme.edit(context: RenderContext<String>, value: MutableValidated<String>) {
                    fieldTheme.textInput {
                        if (context.location!!.path.fields.last().name == "name") input = this
                        content bind value
                    }
                }
            })
        }
        uiTest(content = { form(module) }) {
            // The outline's colour only: typing focuses the input, which widens its outline.
            val plain = input.themeAndBack.theme.outline
            submitAttempted.value = true
            waitFor(description = "the invalid name to be tinted") { input.themeAndBack.theme.outline != plain }
            setValue(findWithAction(tooLong, "setValue")!!.path, "Ann")
            waitFor(description = "the tint to go") { input.themeAndBack.theme.outline == plain }
        }
    }

    @Test
    fun typingDoesNotRebuildTheEditor() = uiTest(content = { form(module()) }) {
        assertEquals(listOf("name", "city"), editorsBuilt)
        submitAttempted.value = true
        setValue(findWithAction(tooLong, "setValue")!!.path, "Ann")
        waitFor(description = "the draft to change") { draft.state.getOrNull()?.name == "Ann" }
        setValue(findWithAction("Ann", "setValue")!!.path, tooLong)
        waitForText("characters:")
        assertEquals(listOf("name", "city"), editorsBuilt)
    }

    @Test
    fun oneKeystrokeChecksTheRecordOnceNotOncePerField() {
        var checks = 0
        val counting = module().apply {
            validators = AnnotationValidators { validate<MaxLength, String> { checks++; null } }
        }
        uiTest(content = { form(counting) }) {
            setValue(findWithAction(tooLong, "setValue")!!.path, "Ann")
            waitFor(description = "the record to be checked") { checks > 0 && draft.state.getOrNull()?.name == "Ann" }
            val afterTyping = checks
            setValue(findWithAction("Ann", "setValue")!!.path, "Bea")
            waitFor(description = "the draft to change") { draft.state.getOrNull()?.name == "Bea" }
            waitFor(description = "the record to be checked") { checks > afterTyping }
            val perCheck = checks - afterTyping
            val before = checks
            counting.validators.validateSkipSuspending(FieldsTestRacer.serializer(), draft.awaitOnce())
            assertEquals(checks - before, perCheck, "one check of the whole record")
            assertEquals(listOf("name", "city"), editorsBuilt)
        }
    }

    @Test
    fun aReadOnlyOrHiddenFieldHoldingInvalidDataBlocksNothing() {
        val readOnly = ModelPermissions.allowAll<FieldsTestRacer>().copy(updateRestrictions = updateRestrictions { it.name.cannotBeModified() })
        val hidden = ModelPermissions.allowAll<FieldsTestRacer>().copy(
            readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib eq 8 } to Modification<FieldsTestRacer> { it.name assign "" }))
        )
        for (permissions in listOf(readOnly, hidden)) {
            uiTest(content = { form(module(permissions)) }) {
                submitAttempted.value = true
                waitFor(description = "the bib to be editable") { findWithAction("7", "setValue") != null }
                assertNull(findWithAction(tooLong, "setValue"), snapshot())
                assertTrue("characters:" !in snapshot(), snapshot())
                assertEquals(emptyList(), racer.issues.awaitOnce())
            }
        }
    }

    @Test
    fun aValueItsUpdateRestrictionsRefuseShowsWhy() = uiTest(content = {
        form(module(ModelPermissions.allowAll<FieldsTestRacer>().copy(updateRestrictions = updateRestrictions { it.address.notNull.city.mustBe { it neq "Orem" } })))
    }) {
        submitAttempted.value = true
        waitFor(description = "the city to be editable") { findWithAction("Provo", "setValue") != null }
        assertTrue(!snapshot().contains("Must be"), snapshot())
        setValue(findWithAction("Provo", "setValue")!!.path, "Orem")
        waitForText("Must be: address city isn't Orem")
    }

    @Test
    fun textThatIsNotAnIdShowsAnIssue() {
        val id = saved.value._id.toString()
        uiTest(content = {
            col {
                submitAttempted = context.submitAttempted
                with(module()) { fieldForm(saved.validated(), FieldsTestRacer._id) }
            }
        }) {
            submitAttempted.value = true
            setValue(findWithAction(id, "setValue")!!.path, "not an id")
            waitForText("Not a valid ID")
            assertEquals(id, saved.value._id.toString(), "the last valid ID stays in the record")
        }
    }

    @Test
    fun aSavedRecordsIdIsReadOnlyAndANewOnesIsEditable() {
        val id = saved.value._id.toString()
        uiTest(content = { with(module()) { fieldForm(racer, FieldsTestRacer._id) } }) {
            waitForText(id)
            assertNull(findWithAction(id, "setValue"), snapshot())
        }
        uiTest(content = { with(module().apply { savedIdsEditable = true }) { fieldForm(racer, FieldsTestRacer._id) } }) {
            waitFor(description = "the id to be editable") { findWithAction(id, "setValue") != null }
        }
        uiTest(content = { with(module()) { fieldForm(saved.validated(), FieldsTestRacer._id) } }) {
            waitFor(description = "the id to be editable") { findWithAction(id, "setValue") != null }
        }
    }
}
