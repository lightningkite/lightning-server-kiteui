@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.SerializationRegistry
import com.lightningkite.services.database.VirtualInstance
import com.lightningkite.services.database.VirtualTypeReference
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.modules.EmptySerializersModule
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A typed ID names its own type, so in a table a record's `_id` column is its key, not a reference to itself. */
class ColumnInfoTypedIdTest {
    @Test
    fun generatedTypedIdColumnIsTheKey() {
        assertTrue(ColumnInfo(RelTeam._id).ctx.hasAnnotation(IS_PRIMARY_KEY_FQN))
    }

    @Test
    fun virtualTypedIdColumnIsTheKey() {
        val registry = SerializationRegistry(EmptySerializersModule())
        registry.registerVirtualDeep(RelTeam.serializer())
        val team = VirtualTypeReference(RelTeam.serializer().descriptor.serialName, listOf(), false).serializer(registry, mapOf())
        @Suppress("UNCHECKED_CAST")
        val id = team.fields!!.first { it.name == "_id" } as Field<VirtualInstance, Any?>
        assertTrue(ColumnInfo(id).ctx.hasAnnotation(IS_PRIMARY_KEY_FQN))
    }

    @Test
    fun referenceToAnotherTypeStaysAReference() {
        assertFalse(ColumnInfo(RelPlayer.relTeam).ctx.hasAnnotation(IS_PRIMARY_KEY_FQN))
    }
}
