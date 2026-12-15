package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.Mask
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.UpdateRestrictions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.lte
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.updateRestrictions
import kotlin.test.Test
import kotlin.test.assertEquals

class PermissionsFieldVisibilityTest {
    private val ann = FieldsTestRacer(bib = 7, name = "Ann", club = "Striders", address = FieldsTestAddress(city = "Provo"))
    private val cy = ann.copy(bib = 8, name = "Cy")

    private fun restricted(restrictions: UpdateRestrictions<FieldsTestRacer>) =
        ModelPermissions.allowAll<FieldsTestRacer>().copy(updateRestrictions = restrictions)

    @Test
    fun noRulesIsEditable() {
        assertEquals(FieldVisibility.EDIT, ModelPermissions.allowAll<FieldsTestRacer>().fieldVisibility(ann, FieldsTestRacer.name))
    }

    @Test
    fun maskHidesWhenItsUnlessFails() {
        val permissions = ModelPermissions.allowAll<FieldsTestRacer>().copy(
            readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib eq 7 } to Modification<FieldsTestRacer> { it.name assign "" }))
        )
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.name))
        assertEquals(FieldVisibility.HIDDEN, permissions.fieldVisibility(cy, FieldsTestRacer.name))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(cy, FieldsTestRacer.bib))
    }

    @Test
    fun noUpdateMakesEveryFieldReadOnly() {
        val permissions = ModelPermissions.allowAll<FieldsTestRacer>().copy(update = Condition { it.bib eq 7 })
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.name))
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(cy, FieldsTestRacer.name))
    }

    @Test
    fun cannotBeModifiedIsReadOnly() {
        val permissions = restricted(updateRestrictions { it.name.cannotBeModified() })
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(ann, FieldsTestRacer.name))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.bib))
    }

    @Test
    fun requiresDecidesOnTheSavedRecord() {
        val permissions = restricted(updateRestrictions { it.name requires (it.bib eq 7) })
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.name))
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(cy, FieldsTestRacer.name))
    }

    @Test
    fun whitelistAllowsOnlyCoveredFields() {
        val permissions = restricted(updateRestrictions(UpdateRestrictions.Mode.Whitelist) { it.name.canBeModified() })
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.name))
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(ann, FieldsTestRacer.bib))
    }

    @Test
    fun whitelistRuleOnAParentCoversItsFields() {
        val permissions = restricted(updateRestrictions(UpdateRestrictions.Mode.Whitelist) { it.address.canBeModified() })
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.city))
    }

    @Test
    fun whitelistRuleOnANestedFieldLeavesItsContainerEditableButNotItsSiblings() {
        val permissions = restricted(updateRestrictions(UpdateRestrictions.Mode.Whitelist) { it.address.notNull.city.canBeModified() })
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.city))
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.gateCode))
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(ann, FieldsTestRacer.name))
    }

    @Test
    fun ruleOnAParentLocksANestedPath() {
        val permissions = restricted(updateRestrictions { it.address.cannotBeModified() })
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(ann, FieldsTestRacer.address))
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.city))
    }

    @Test
    fun ruleOnANestedFieldLocksOnlyThatField() {
        val permissions = restricted(updateRestrictions { it.address.notNull.city.cannotBeModified() })
        assertEquals(FieldVisibility.READ, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.city))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.gateCode))
    }

    @Test
    fun maskOnAParentHidesANestedPath() {
        val permissions = ModelPermissions.allowAll<FieldsTestRacer>().copy(
            readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib eq 8 } to Modification<FieldsTestRacer> { it.address assign null }))
        )
        assertEquals(FieldVisibility.HIDDEN, permissions.fieldVisibility(ann, FieldsTestRacer.address))
        assertEquals(FieldVisibility.HIDDEN, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.city))
    }

    @Test
    fun maskOnANestedFieldHidesOnlyThatField() {
        val permissions = ModelPermissions.allowAll<FieldsTestRacer>().copy(
            readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib eq 8 } to Modification<FieldsTestRacer> { it.address.notNull.city assign "" }))
        )
        assertEquals(FieldVisibility.HIDDEN, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.city))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address.notNull.gateCode))
    }

    @Test
    fun creatingIsAlwaysEditable() {
        val permissions = ModelPermissions<FieldsTestRacer>()
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(null, FieldsTestRacer.name))
    }

    /**
     * A leaf field is editable exactly when the server would accept assigning it.  Containers aren't compared: forms
     * save the leaf fields inside them, never the container as a whole.
     */
    @Test
    fun agreesWithTheServerOnLeafAssignments() {
        val assignments: List<Pair<AnyOptic<FieldsTestRacer>, Modification<FieldsTestRacer>>> = listOf(
            FieldsTestRacer.name to Modification<FieldsTestRacer> { it.name assign "Bea" },
            FieldsTestRacer.bib to Modification<FieldsTestRacer> { it.bib assign 9 },
            FieldsTestRacer.club to Modification<FieldsTestRacer> { it.club assign "Harriers" },
            FieldsTestRacer.address.notNull.city to Modification<FieldsTestRacer> { it.address.notNull.city assign "Orem" },
            FieldsTestRacer.address.notNull.gateCode to Modification<FieldsTestRacer> { it.address.notNull.gateCode assign "1234" },
        )
        val setups = listOf(
            ModelPermissions.allowAll(),
            ModelPermissions.allowAll<FieldsTestRacer>().copy(update = Condition { it.bib eq 7 }),
            restricted(updateRestrictions { it.name.cannotBeModified() }),
            restricted(updateRestrictions { it.name requires (it.bib eq 7); it.club requires (it.name eq "Cy") }),
            restricted(updateRestrictions { it.address.cannotBeModified() }),
            restricted(updateRestrictions { it.address.notNull.city requires (it.bib eq 8) }),
            restricted(updateRestrictions { it.address.notNull.city.cannotBeModified() }),
            restricted(updateRestrictions(UpdateRestrictions.Mode.Whitelist) { it.name.canBeModified(); it.address.canBeModified() }),
            restricted(updateRestrictions(UpdateRestrictions.Mode.Whitelist) { it.address.notNull.city.canBeModified() }),
            restricted(updateRestrictions(UpdateRestrictions.Mode.Whitelist) {
                it.address.canBeModified()
                it.address.notNull.gateCode.cannotBeModified()
            }),
        )
        for ((index, permissions) in setups.withIndex()) {
            for (saved in listOf(ann, cy)) {
                for ((path, assignment) in assignments) {
                    assertEquals(
                        permissions.allowed(assignment)(saved),
                        permissions.fieldVisibility(saved, path) == FieldVisibility.EDIT,
                        "setup $index, ${saved.name}, $path",
                    )
                }
                // "Add" and "Remove" on the address section, offered when the section is editable and may be assigned whole.
                for (value in listOf(null, FieldsTestAddress(city = "Orem"))) {
                    assertEquals(
                        permissions.allowed(Modification { it.address assign value })(saved),
                        permissions.fieldVisibility(saved, FieldsTestRacer.address) == FieldVisibility.EDIT &&
                            permissions.mayAssign(saved, FieldsTestRacer.address, value),
                        "setup $index, ${saved.name}, address assign $value",
                    )
                }
            }
        }
    }

    @Test
    fun aRuleBelowASectionForbidsAssigningItWholeThoughTheSectionStaysEditable() {
        for (permissions in listOf(
            restricted(updateRestrictions { it.address.notNull.city.cannotBeModified() }),
            restricted(updateRestrictions(UpdateRestrictions.Mode.Whitelist) { it.address.notNull.city.canBeModified() }),
        )) {
            assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(ann, FieldsTestRacer.address))
            assertEquals(false, permissions.mayAssign(ann, FieldsTestRacer.address, null))
            assertEquals(false, permissions.mayAssign(ann, FieldsTestRacer.address, FieldsTestAddress()))
        }
        assertEquals(true, ModelPermissions.allowAll<FieldsTestRacer>().mayAssign(ann, FieldsTestRacer.address, null))
    }

    // A mask whose condition reads the field it masks sees the placeholder, and when the placeholder passes that
    // condition, the field shows it as if it were the value: here a bib over 100 is masked to 0, which "at most 100" passes.
    @Test
    fun aMaskThatReadsTheFieldItMasksSeesThePlaceholder() {
        val permissions = ModelPermissions.allowAll<FieldsTestRacer>().copy(
            readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib lte 100 } to Modification<FieldsTestRacer> { it.bib assign 0 }))
        )
        val asStored = ann.copy(bib = 500)
        val asSent = permissions.mask(asStored)
        assertEquals(0, asSent.bib)
        assertEquals(FieldVisibility.HIDDEN, permissions.fieldVisibility(asStored, FieldsTestRacer.bib))
        assertEquals(FieldVisibility.EDIT, permissions.fieldVisibility(asSent, FieldsTestRacer.bib), "the placeholder 0 shows as the bib")
    }
}
