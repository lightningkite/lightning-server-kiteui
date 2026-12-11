package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.LateInitSignal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.reactive.lensing.validation.MutableValidated
import kotlinx.serialization.builtins.serializer
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.Mask
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.updateRestrictions
import com.lightningkite.reactive.core.InternalReactiveApi
import com.lightningkite.reactive.context.ReactiveLoading
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.time.Duration.Companion.milliseconds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PermissionsRenderingTest {
    private val saved = Signal(FieldsTestRacer(bib = 7, name = "Ann", club = "Striders", address = FieldsTestAddress(city = "Provo", street = "Main St")))
    private val draft = Draft(saved)
    private val racer = draft.validated()

    /** Names of the String fields whose editors were built, in order. */
    private val editorsBuilt = mutableListOf<String>()

    private fun module(permissions: suspend () -> ModelPermissions<FieldsTestRacer>) = FormModule().apply {
        defaults()
        register(TypeMatch.exactly(String.serializer()), object : EditRenderer<String> {
            override val id = RendererId("counted-text")
            override val name = "Counted text"
            override val intent = "Text, noting each editor built."
            override fun priority(context: RenderContext<String>, module: FormModule): Float = 3f

            context(module: FormModule)
            override fun ElementWriter.CanAddTheme.edit(context: RenderContext<String>, value: MutableValidated<String>) {
                editorsBuilt += context.location!!.path.fields.last().name
                val writer = this
                with(TextInput) { writer.edit(context, value) }
            }
        })
        types = listOf(
            TypeInfo(
                FieldsTestRacer.serializer(),
                cache = { error("cache not exercised") },
                page = { null },
                renderToString = { "" },
                permissions = permissions,
            ),
        )
    }

    private fun allowAllBut(edit: ModelPermissions<FieldsTestRacer>.() -> ModelPermissions<FieldsTestRacer>) =
        ModelPermissions.allowAll<FieldsTestRacer>().edit()

    @Test
    fun aMaskedFieldIsAbsent() = uiTest(content = {
        val module = module {
            allowAllBut { copy(readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib eq 8 } to Modification<FieldsTestRacer> { it.name assign "" }))) }
        }
        with(module) { col { field(racer, FieldsTestRacer.name); field(racer, FieldsTestRacer.bib) } }
    }) {
        waitFor(description = "the bib to render") { snapshot().contains("\"Bib\"") }
        assertTrue(!snapshot().contains("Ann"), snapshot())
    }

    @Test
    fun aRestrictedFieldIsAViewAndAnUnrestrictedOneAnEditor() = uiTest(content = {
        val module = module { allowAllBut { copy(updateRestrictions = updateRestrictions { it.name.cannotBeModified() }) } }
        with(module) { col { field(racer, FieldsTestRacer.name); field(racer, FieldsTestRacer.address.notNull.city) } }
    }) {
        waitFor(description = "the city to be editable") { findWithAction("Provo", "setValue") != null }
        assertTrue(snapshot().contains("Ann"), snapshot())
        assertNull(findWithAction("Ann", "setValue"), snapshot())
    }

    @Test
    fun fieldsAreReadOnlyUntilPermissionsLoad() {
        val loaded = CompletableDeferred<ModelPermissions<FieldsTestRacer>>()
        uiTest(content = {
            with(module { loaded.await() }) { field(racer, FieldsTestRacer.name) }
        }) {
            waitFor(description = "the name to show") { snapshot().contains("Ann") }
            assertNull(findWithAction("Ann", "setValue"), snapshot())
            loaded.complete(ModelPermissions.allowAll())
            waitFor(description = "the name to become editable") { findWithAction("Ann", "setValue") != null }
        }
    }

    private val loadedPermissions = LateInitSignal<ModelPermissions<FieldsTestRacer>>()

    // Outside the `remember` below on purpose, as in the admin: inside one, `awaitOnce()` is ReactiveContext's
    // deprecated `once()`, which throws ReactiveLoading rather than waiting.
    private suspend fun awaitLoadedPermissions() = loadedPermissions.awaitOnce()

    @Test
    fun permissionsWaitingOnAReactiveThatIsStillLoadingArriveWithoutAnError() {
        val reported = mutableListOf<Throwable>()
        val previous = Reactive.reportException
        Reactive.reportException = { reported += it; previous(it) }
        try {
            var builds = 0
            // As the admin builds its module: in a reactive calculation the screens read.
            val forms = remember { builds++; module(::awaitLoadedPermissions) }
            uiTest(content = {
                col { reactive { clearChildren(); with(forms()) { field(racer, FieldsTestRacer.name) } } }
            }) {
                waitFor(description = "the name to show") { snapshot().contains("Ann") }
                assertNull(findWithAction("Ann", "setValue"), snapshot())
                loadedPermissions.set(ModelPermissions.allowAll())
                waitFor(description = "the name to become editable") { findWithAction("Ann", "setValue") != null }
                assertEquals(1, builds, "the module must not be rebuilt for the permissions to arrive")
            }
            assertEquals(emptyList(), reported)
        } finally {
            Reactive.reportException = previous
        }
    }

    @Test
    fun failingToLoadPermissionsLeavesTheFieldsReadOnlyAndSaysSoOnce() = uiTest(content = {
        with(module { error("no permissions endpoint") }) { fields(racer, listOf(FieldsTestRacer.name, FieldsTestRacer.address)) }
    }) {
        waitForText("Your permissions couldn't be loaded")
        val snapshot = snapshot()
        assertEquals(1, Regex("permissions couldn't be loaded").findAll(snapshot).count(), snapshot)
        assertTrue("Ann" in snapshot && "Provo" in snapshot, snapshot)
        assertNull(findWithAction("Ann", "setValue"), snapshot)
        assertNull(findWithAction("Provo", "setValue"), snapshot)
        assertTrue(findClickable("Remove").isEmpty(), snapshot)
    }

    /** Runs [action], returning the lines it printed that start with WARN. */
    private fun warningsDuring(action: () -> Unit): List<String> {
        val previous = System.out
        val printed = ByteArrayOutputStream()
        System.setOut(PrintStream(printed, true))
        try {
            action()
        } finally {
            System.setOut(previous)
        }
        return printed.toString().lines().filter { it.startsWith("WARN") }
    }

    private fun assertPermissionsFail(permissions: suspend () -> ModelPermissions<FieldsTestRacer>) {
        val warnings = warningsDuring {
            uiTest(content = {
                with(module(permissions)) { fields(racer, listOf(FieldsTestRacer.name)) }
            }) {
                waitForText("Your permissions couldn't be loaded")
                assertNull(findWithAction("Ann", "setValue"), snapshot())
            }
        }
        assertEquals(1, warnings.count { "permissions of ${FieldsTestRacer.serializer().descriptor.serialName}" in it }, warnings.toString())
    }

    @Test
    @OptIn(InternalReactiveApi::class)
    fun permissionsThrowingSomethingThatIsNotAnExceptionFail() = assertPermissionsFail { throw ReactiveLoading }

    @Test
    fun permissionsTimingOutInsideTheirOwnCodeFail() = assertPermissionsFail {
        withTimeout(10.milliseconds) { awaitCancellation() }
    }

    @Test
    fun cancellingThePermissionsLoadItselfIsNotAFailure() {
        val warnings = warningsDuring {
            uiTest(content = {
                with(module { currentCoroutineContext().cancel(); awaitCancellation() }) { fields(racer, listOf(FieldsTestRacer.name)) }
            }) {
                waitFor(description = "the name to show") { snapshot().contains("Ann") }
                delay(200)
                assertTrue("couldn't be loaded" !in snapshot(), snapshot())
                assertNull(findWithAction("Ann", "setValue"), snapshot())
            }
        }
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun aModuleAndItsCopyLoadThePermissionsOnce() {
        var loads = 0
        val module = module {
            loads++
            ModelPermissions.allowAll()
        }
        val copy = module.copy()
        uiTest(content = {
            col {
                with(module) { field(racer, FieldsTestRacer.name) }
                with(copy) { field(racer, FieldsTestRacer.address.notNull.city) }
            }
        }) {
            waitFor(description = "both fields to be editable") { findWithAction("Ann", "setValue") != null && findWithAction("Provo", "setValue") != null }
            assertEquals(1, loads)
        }
    }

    @Test
    fun aRecordThatIsNotADraftIsNew() = uiTest(content = {
        val newRacer = saved.validated()
        with(module { ModelPermissions() }) { field(newRacer, FieldsTestRacer.name) }
    }) {
        waitFor(description = "the name to be editable") { findWithAction("Ann", "setValue") != null }
    }

    @Test
    fun aLockedFieldUnderANullableDataClassIsLockedWhileItsSiblingStaysEditable() = uiTest(content = {
        val module = module { allowAllBut { copy(updateRestrictions = updateRestrictions { it.address.notNull.city.cannotBeModified() }) } }
        with(module) { field(racer, FieldsTestRacer.address) }
    }) {
        waitFor(description = "the street to be editable") { findWithAction("Main St", "setValue") != null }
        assertTrue(snapshot().contains("Provo"), snapshot())
        assertNull(findWithAction("Provo", "setValue"), snapshot())
    }

    @Test
    fun aMaskedFieldUnderANullableDataClassIsHiddenWhileItsSiblingStaysEditable() = uiTest(content = {
        val module = module {
            allowAllBut { copy(readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib eq 8 } to Modification<FieldsTestRacer> { it.address.notNull.city assign "" }))) }
        }
        with(module) { field(racer, FieldsTestRacer.address) }
    }) {
        waitFor(description = "the street to be editable") { findWithAction("Main St", "setValue") != null }
        assertTrue(!snapshot().contains("Provo"), snapshot())
    }

    @Test
    fun editingAndSavingRebuildOnlyWhatChanged() = uiTest(content = {
        val module = module { allowAllBut { copy(updateRestrictions = updateRestrictions { it.name requires (it.bib eq 7) }) } }
        with(module) { col { field(racer, FieldsTestRacer.name); field(racer, FieldsTestRacer.address.notNull.city) } }
    }) {
        waitFor(description = "the name to be editable") { findWithAction("Ann", "setValue") != null }
        assertEquals(listOf("name", "city"), editorsBuilt)

        setValue(findWithAction("Ann", "setValue")!!.path, "Bea")
        waitFor(description = "the draft to change") { draft.state.getOrNull()?.name == "Bea" }
        assertEquals(listOf("name", "city"), editorsBuilt, "typing must not rebuild an editor")

        draft.set(draft.awaitOnce().copy(bib = 8))
        draft.publish()
        waitFor(description = "the name to become read-only") { findWithAction("Bea", "setValue") == null }
        assertNotNull(findWithAction("Provo", "setValue"), snapshot())
        assertEquals(listOf("name", "city"), editorsBuilt, "saving must rebuild only the field whose visibility changed")
    }
}
