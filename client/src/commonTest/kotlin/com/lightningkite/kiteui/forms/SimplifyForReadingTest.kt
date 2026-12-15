package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.UpdateRestrictions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.inside
import kotlin.test.Test
import kotlin.test.assertEquals

class SimplifyForReadingTest {
    private val titleIsA = Condition<StatusTestRecord> { it.title eq "A" }

    @Test
    fun redundantPartsAreDropped() {
        assertEquals("title is A", Condition.And(listOf(Condition.Always, Condition.And(listOf(titleIsA)))).simplifyForReading().toHumanReadableString())
        assertEquals("title is A", Condition.Or(listOf(Condition.Never, titleIsA)).simplifyForReading().toHumanReadableString())
    }

    @Test
    fun aTestEveryValueOfAnEnumPassesIsAlways() {
        val anyStage = Condition<StatusTestRecord> { it.stage inside StatusTestStage.entries }
        assertEquals(Condition.Always, Condition.Or(listOf(anyStage, titleIsA)).simplifyForReading())
        assertEquals("title is A", Condition.And(listOf(anyStage, titleIsA)).simplifyForReading().toHumanReadableString())
    }

    @Test
    fun aNullableEnumIsNotCoveredByItsValues() {
        val anySetStage = Condition<StatusTestRecord> { it.stageBefore inside StatusTestStage.entries }
        assertEquals(anySetStage, anySetStage.simplifyForReading())
    }

    @Test
    fun whyAnUpdateIsRefusedIsWordedSimply() {
        val permissions = ModelPermissions<StatusTestRecord>(
            all = Condition.Always,
            updateRestriction = UpdateRestrictions(
                fields = listOf(UpdateRestrictions.Part(StatusTestRecord.title, Condition.Always, Condition.And(listOf(Condition.Always, titleIsA)))),
            ),
        )
        val saved = StatusTestRecord(title = "A")
        assertEquals("Must be: title is A", permissions.limitedToIssue(saved, saved.copy(title = "B"), StatusTestRecord.title))
    }
}
