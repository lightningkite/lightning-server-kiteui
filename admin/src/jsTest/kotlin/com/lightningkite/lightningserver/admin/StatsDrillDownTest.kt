package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.Mask
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals

class StatsDrillDownTest {
    @Serializable
    enum class Stage { Open, Closed }

    @Serializable
    data class Ticket(override val _id: String = "", val stage: Stage = Stage.Open, val owner: String? = null) : HasId<String>

    @Suppress("UNCHECKED_CAST")
    private fun field(name: String) = Ticket.serializer().fields!!.first { it.name == name } as Field<Ticket, Any?>

    private val stage = field("stage")
    private val owner = field("owner")
    private val earlier = Condition.OnField(stage, Condition.Equal<Any?>(Stage.Closed))

    @Test
    fun aGroupIsAddedAsItsOwnPart() {
        assertEquals(
            Condition.And(listOf(earlier, Condition.OnField(stage, Condition.Equal<Any?>(Stage.Open)))),
            drillDownCondition(Condition.And(listOf(earlier)), stage as Optic<Ticket, Any?>, Stage.Open),
        )
        assertEquals(
            Condition.And(listOf(Condition.OnField(stage, Condition.Equal<Any?>(Stage.Open)))),
            drillDownCondition(Condition.Always, stage as Optic<Ticket, Any?>, Stage.Open),
        )
    }

    @Test
    fun aValueOfANullableFieldIsCheckedPastNull() {
        assertEquals(
            Condition.And(listOf(Condition.OnField(owner, Condition.IfNotNull(Condition.Equal<Any?>("Ann")) as Condition<Any?>))),
            drillDownCondition(Condition.Always, owner as Optic<Ticket, Any?>, "Ann"),
        )
    }

    @Test
    fun theNullGroupIsNotSet() {
        assertEquals(
            Condition.And(listOf(Condition.OnField(owner, Condition.Equal<Any?>(null)))),
            drillDownCondition(Condition.Always, owner as Optic<Ticket, Any?>, null),
        )
    }

    @Test
    fun shares() {
        assertEquals("25%", percentOf(1, 4))
        assertEquals("33%", percentOf(1, 3))
        assertEquals("<1%", percentOf(1, 1000))
        assertEquals("0%", percentOf(0, 0))
        assertEquals("100%", percentOf(7, 7))
    }

    @Test
    fun onlyAFieldNeverMaskedCountsAllRows() {
        @Suppress("UNCHECKED_CAST")
        val ownerOf = owner as Field<UnknownModel, Any?>
        @Suppress("UNCHECKED_CAST")
        val stageOf = stage as Field<UnknownModel, Any?>
        val masked = ModelPermissions.allowAll<UnknownModel>().copy(
            readMask = Mask(listOf(Condition.OnField(stageOf, Condition.Equal<Any?>(Stage.Open)) to Modification.OnField(ownerOf, Modification.Assign(null))))
        )
        assertEquals(false, masked.countsAllRowsOf(ownerOf))
        assertEquals(true, masked.countsAllRowsOf(stageOf))
        assertEquals(true, ModelPermissions.allowAll<UnknownModel>().countsAllRowsOf(ownerOf))
        assertEquals(false, (null as ModelPermissions<UnknownModel>?).countsAllRowsOf(stageOf), "unknown permissions")
    }
}
