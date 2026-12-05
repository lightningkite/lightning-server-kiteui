package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.updateRestrictions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OptionalSectionRenderingTest {
    private val module = FormModule().apply { defaults() }

    @Test
    fun addCreatesTheDefaultAndRemoveClearsIt() {
        val saved = Signal(FieldsTestRacer(address = null))
        uiTest(content = { with(module) { field(saved.validated(), FieldsTestRacer.address) } }) {
            assertTrue("Remove" !in snapshot(), snapshot())
            click(findClickable("Add Address").first().path)
            waitFor(description = "the address to be added") { saved.value.address == FieldsTestAddress() }
            waitFor(description = "the section to show") { findClickable("Remove").isNotEmpty() }
            assertTrue("\"City\"" in snapshot(), snapshot())

            click(findClickable("Remove").first().path)
            waitFor(description = "the address to be removed") { saved.value.address == null }
            waitFor(description = "Add to come back") { findClickable("Add Address").isNotEmpty() }
        }
    }

    @Test
    fun editingANestedFieldWritesBack() {
        val saved = Signal(FieldsTestRacer(address = FieldsTestAddress(city = "Provo")))
        uiTest(content = { with(module) { field(saved.validated(), FieldsTestRacer.address) } }) {
            setValue(assertNotNull(findWithAction("Provo", "setValue"), snapshot()).path, "Orem")
            waitFor(description = "the city to be written back") { saved.value.address?.city == "Orem" }
        }
    }

    @Test
    fun aLockedNestedFieldStaysLocked() {
        val draft = Draft(Signal(FieldsTestRacer(address = FieldsTestAddress(city = "Provo", street = "Main"))))
        val locked = FormModule().apply {
            defaults()
            typeInfo = { name ->
                if (name == FieldsTestRacer.serializer().descriptor.serialName) TypeInfo(
                    FieldsTestRacer.serializer(),
                    cache = { error("cache not exercised") },
                    page = { null },
                    renderToString = { "" },
                    permissions = {
                        ModelPermissions.allowAll<FieldsTestRacer>().copy(updateRestrictions = updateRestrictions { it.address.notNull.city.cannotBeModified() })
                    },
                ) else null
            }
        }
        uiTest(content = { with(locked) { field(draft.validated(), FieldsTestRacer.address) } }) {
            waitFor(description = "the street to be editable") { findWithAction("Main", "setValue") != null }
            assertTrue("Provo" in snapshot(), snapshot())
            assertNull(findWithAction("Provo", "setValue"), snapshot())
        }
    }

    @Test
    fun theViewSaysNotSetWhenAbsent() {
        val saved: Reactive<FieldsTestRacer> = Signal(FieldsTestRacer(address = null))
        uiTest(content = { with(module) { field(saved, FieldsTestRacer.address) } }) {
            val snapshot = snapshot()
            assertTrue("\"Address\"" in snapshot && "Not set" in snapshot, snapshot)
            assertEquals(0, findClickable("Add Address").size, snapshot)
        }
    }
}
