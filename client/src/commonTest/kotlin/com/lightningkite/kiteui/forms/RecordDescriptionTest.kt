package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.Denormalized
import com.lightningkite.services.data.Multiline
import com.lightningkite.services.data.MultipleReferences
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.data.References
import com.lightningkite.services.data.Status
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.files.ServerFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Queryable
data class DescribeTestVisit(
    override val _id: Uuid = Uuid.random(),
    val name: String = "",
    @Status val stage: StatusTestStage = StatusTestStage.Draft,
    @References(FkTestUser::class) val host: Uuid = Uuid.random(),
    val org: FkTestOrg.ID = FkTestOrg.ID(Uuid.random()),
    @MultipleReferences(FkTestUser::class) val guests: List<Uuid> = listOf(),
    val photo: ServerFile? = null,
    @Multiline val notes: String = "",
    @Denormalized val hostName: String = "",
    val endedAt: Instant? = null,
    val at: Instant = Instant.fromEpochSeconds(0),
) : HasId<Uuid>

class RecordDescriptionTest {
    private val visit = describeSchema(DescribeTestVisit.serializer())
    private fun List<Optic<*, *>>.names() = map { path -> path.fields.joinToString(".") { it.name } }

    @Test
    fun theTitleIsTheDefaultTitleFields() {
        assertEquals(listOf("name"), visit.title.names())
    }

    @Test
    fun statusesAreTheStatusFields() {
        assertEquals(listOf("stage"), visit.statuses.names())
    }

    @Test
    fun parentsAreSingleReferencesToAnotherType() {
        assertEquals(listOf("host", "org"), visit.parents.names())
        assertTrue(describeSchema(FkTestOrg.serializer()).parents.isEmpty(), "an _id naming its own type is the record's key")
        assertEquals(listOf("_id"), describeSchema(FkTestProfile.serializer()).parents.names(), "an _id naming another type is a one-to-one")
    }

    @Test
    fun imagesAreTheFileFields() {
        assertEquals(listOf("photo"), visit.images.names())
    }

    @Test
    fun longTextIsTheMultilineFields() {
        assertEquals(listOf("notes"), visit.longText.names())
    }

    @Test
    fun bookkeepingIsTheIdAndTheDenormalizedFields() {
        assertEquals(listOf("_id", "hostName"), visit.bookkeeping.names())
    }

    @Test
    fun theMainDateIsTheTimestampTheNaturalSortUses() {
        assertEquals(listOf("at"), listOfNotNull(visit.mainDate).names())
        assertEquals(listOf("at" to false), DescribeTestVisit.serializer().naturalSort().map { it.field.toString() to it.ascending })
    }

    @Test
    fun aModuleWorksOutEachTypeOnce() {
        val module = FormModule()
        assertSame(module.describe(DescribeTestVisit.serializer()), module.describe(DescribeTestVisit.serializer()))
        assertEquals(visit, module.describe(DescribeTestVisit.serializer()))
    }
}
