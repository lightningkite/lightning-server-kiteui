package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.MultipleReferences
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.data.References
import com.lightningkite.services.data.Reverse
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.SerializationRegistry
import com.lightningkite.services.database.TypedId
import com.lightningkite.services.database.VirtualTypeReference
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.EmptySerializersModule
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

@Queryable
data class RelTeam(
    override val _id: RelTeam.ID = ID(Uuid.random()),
    val name: String = "",
) : HasId<RelTeam.ID> {
    @Serializable
    @JvmInline
    @References(RelTeam::class)
    value class ID(override val raw: Uuid) : TypedId<Uuid, ID>
}

@Serializable
data class RelNotAModel(val x: Int = 0)

@Suppress("DEPRECATION")
@Queryable
data class RelPlayer(
    override val _id: Uuid = Uuid.random(),
    val relTeam: RelTeam.ID,
    val formerTeam: RelTeam.ID? = null,
    @Reverse("Captains") val captainOf: RelTeam.ID? = null,
    @References(RelTeam::class) val rawTeam: Uuid = Uuid.random(),
    @References(RelTeam::class, reverseName = "Legacy Players") val legacyTeam: Uuid? = null,
    val tryouts: Set<RelTeam.ID> = setOf(),
    val visits: List<RelTeam.ID>? = null,
    @MultipleReferences(RelTeam::class) val fanOf: List<Uuid> = listOf(),
    @References(RelNotAModel::class) val unknown: Uuid? = null,
) : HasId<Uuid>

@Queryable
data class RelTrophy(
    override val _id: Uuid = Uuid.random(),
    val wonBy: RelTeam.ID,
    @References(RelPlayer::class) val presentedBy: Uuid? = null,
) : HasId<Uuid>

class ReverseRelationTest {
    private fun <T : HasId<ID>, ID : Comparable<ID>> info(serializer: KSerializer<T>) = TypeInfo(
        serializer,
        cache = { error("cache not exercised") },
        page = { null },
        renderToString = { "" },
    )

    private val team = info(RelTeam.serializer())
    private val player = info(RelPlayer.serializer())
    private val module = FormModule().apply {
        types = listOf(team, player)
    }
    private val teamName = RelTeam.serializer().descriptor.serialName

    @Suppress("UNCHECKED_CAST")
    private fun relation(field: String) =
        module.reverseRelations(teamName).single { it.field.fields.single().name == field } as ReverseRelation<RelPlayer, Uuid>

    @Test
    fun everyShapeOfReferenceIsFoundAndNamed() {
        assertEquals(
            mapOf(
                "relTeam" to "Rel Players",
                "formerTeam" to "Former Team – Rel Players",
                "captainOf" to "Captains",
                "rawTeam" to "Raw Team – Rel Players",
                "legacyTeam" to "Legacy Players",
                "tryouts" to "Tryouts – Rel Players",
                "visits" to "Visits – Rel Players",
                "fanOf" to "Fan Of – Rel Players",
            ),
            module.reverseRelations(teamName).associate { it.field.fields.single().name to it.name },
        )
    }

    @Test
    fun theOnlyFieldPointingAtATypeIsNamedForItsModelAlone() {
        val withTrophies = FormModule().apply { types = listOf(team, player, info(RelTrophy.serializer())) }
        val fromTrophies = listOf(teamName, RelPlayer.serializer().descriptor.serialName)
            .flatMap { withTrophies.reverseRelations(it) }
            .filter { it.type.serializer.descriptor.serialName == RelTrophy.serializer().descriptor.serialName }
        assertEquals(
            mapOf("wonBy" to "Rel Trophies", "presentedBy" to "Rel Trophies"),
            fromTrophies.associate { it.field.fields.single().name to it.name },
        )
    }

    @Test
    fun ownIdIsNotARelation() {
        assertEquals(listOf(), module.reverseRelations(teamName).filter { it.type === team })
    }

    @Test
    fun unknownTargetIsSkipped() {
        assertEquals(listOf(), module.reverseRelations(RelNotAModel.serializer().descriptor.serialName))
    }

    @Test
    fun conditionMatchesEachShape() {
        val id = RelTeam.ID(Uuid.random())
        val other = RelTeam.ID(Uuid.random())
        val base = RelPlayer(relTeam = other)

        assertTrue(relation("relTeam").condition(id)(base.copy(relTeam = id)))
        assertFalse(relation("relTeam").condition(id)(base))

        assertTrue(relation("formerTeam").condition(id)(base.copy(formerTeam = id)))
        assertFalse(relation("formerTeam").condition(id)(base))

        assertTrue(relation("rawTeam").condition(id.raw)(base.copy(rawTeam = id.raw)))
        assertFalse(relation("rawTeam").condition(id.raw)(base))

        assertTrue(relation("tryouts").condition(id)(base.copy(tryouts = setOf(other, id))))
        assertFalse(relation("tryouts").condition(id)(base.copy(tryouts = setOf(other))))

        assertTrue(relation("visits").condition(id)(base.copy(visits = listOf(id))))
        assertFalse(relation("visits").condition(id)(base))

        assertTrue(relation("fanOf").condition(id.raw)(base.copy(fanOf = listOf(id.raw))))
        assertFalse(relation("fanOf").condition(id.raw)(base))
    }

    /** The admin's types are virtual: a typed ID becomes the Uuid it wraps, so a collection's element annotations come from the registry. */
    @Test
    fun virtualTypesFindTheSameRelations() {
        val registry = SerializationRegistry(EmptySerializersModule())
        registry.registerVirtualDeep(RelPlayer.serializer())
        @Suppress("UNCHECKED_CAST")
        val virtualPlayer = VirtualTypeReference(RelPlayer.serializer().descriptor.serialName, listOf(), false)
            .serializer(registry, mapOf()) as KSerializer<HasId<Comparable<Comparable<*>>>>
        val virtualModule = FormModule().apply {
            types = listOf(team, info(virtualPlayer))
        }
        assertEquals(
            setOf("relTeam", "formerTeam", "captainOf", "rawTeam", "legacyTeam", "tryouts", "visits", "fanOf"),
            virtualModule.reverseRelations(teamName).map { it.field.fields.single().name }.toSet(),
        )
    }

    /** `field`/`fields` tell a typed `_id` naming its own type (the record's key) from a foreign key by the field's owner. */
    @Test
    fun virtualFieldsKnowTheirOwner() {
        val registry = SerializationRegistry(EmptySerializersModule())
        registry.registerVirtualDeep(RelTeam.serializer())
        val virtualTeam = VirtualTypeReference(teamName, listOf(), false).serializer(registry, mapOf())
        assertEquals(teamName, virtualTeam.fields!!.first { it.name == "_id" }.ownerSerialName())
    }
}
