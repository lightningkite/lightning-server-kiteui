package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.MaxLength
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.neq
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.updateRestrictions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@Queryable
data class ValidationTestTeam(@MaxLength(3) val tags: List<String> = listOf())

class ValidationIssuesTest {
    private val module = FormModule()

    @Test
    fun annotationIssuesAreFoundByTheFieldsPath() {
        val racer = FieldsTestRacer(bib = 10000, name = "x".repeat(21), address = FieldsTestAddress(city = "y".repeat(21)))
        val issues = module.annotationIssues(FieldsTestRacer.serializer(), racer)
        assertEquals("Too long; maximum 20 characters allowed", issues.issueFor(FieldsTestRacer.name))
        assertEquals("Out of range; expected to be between 0 and 9999", issues.issueFor(FieldsTestRacer.bib))
        assertEquals("Too long; maximum 20 characters allowed", issues.issueFor(FieldsTestRacer.address.notNull.city))
        assertNull(issues.issueFor(FieldsTestRacer.address), "an issue inside a nested record belongs to the field in it")
        assertNull(issues.issueFor(FieldsTestRacer.club))
    }

    @Test
    fun anIssueWithACollectionsElementIsTheCollectionFieldsIssue() {
        val issues = module.annotationIssues(ValidationTestTeam.serializer(), ValidationTestTeam(listOf("ok", "too long")))
        assertEquals("Too long; maximum 3 characters allowed", issues.issueFor(ValidationTestTeam.tags))
    }

    @Test
    fun aChangedValueOutsideLimitedToIsWordedWithTheCondition() {
        val permissions = ModelPermissions.allowAll<FieldsTestRacer>()
            .copy(updateRestrictions = updateRestrictions { it.name.mustBe { it neq "Bob" } })
        val ann = FieldsTestRacer(name = "Ann")
        val bob = ann.copy(name = "Bob")
        assertEquals("Must be: name isn't Bob", permissions.limitedToIssue(ann, bob, FieldsTestRacer.name))
        assertNull(permissions.limitedToIssue(ann, ann.copy(name = "Cy"), FieldsTestRacer.name))
        assertNull(permissions.limitedToIssue(bob, bob, FieldsTestRacer.name), "an unchanged value isn't sent, so isn't checked")
        assertNull(permissions.limitedToIssue(ann, bob.copy(bib = 5), FieldsTestRacer.bib), "the rule is on another field")
    }
}
