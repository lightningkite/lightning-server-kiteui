package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.MaxSize
import com.lightningkite.services.data.MultipleReferences
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.data.References
import com.lightningkite.services.database.HasId
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

@Queryable
data class RefTestTeam(
    override val _id: Uuid = Uuid.random(),
    @References(FkTestUser::class) val captain: Uuid = Uuid.NIL,
    @MultipleReferences(FkTestUser::class) @MaxSize(3) val members: List<Uuid> = listOf(),
) : HasId<Uuid>

@Suppress("UNCHECKED_CAST")
class CollectionElementContextTest {
    private val module = FormModule().apply {
        defaults()
        typeInfo = { name ->
            if (name == FkTestUser.serializer().descriptor.serialName) TypeInfo(
                FkTestUser.serializer(),
                cache = { error("cache not exercised") },
                page = { null },
                renderToString = { "" },
            ) else null
        }
    }
    private val uuid = Uuid.serializer() as KSerializer<Any?>

    @Test
    fun isOneOfOnAReferenceIsASetOfReferencePickers() {
        // The simple filter's "is one of" puts the field's annotations on a Set of its type.
        val set = RenderContext(SetSerializer(Uuid.serializer()) as KSerializer<Any?>, RefTestTeam.captain.serializableAnnotations)
        assertEquals<Renderer<*>>(SetRenderer, module.select(set))
        assertEquals<Renderer<*>>(ForeignKeyRenderer, module.select(set.elementContext(uuid)))
    }

    @Test
    fun multipleReferencesElementsArePickersButKeepNoCollectionAnnotations() {
        val list = RenderContext(RefTestTeam.members.serializer as KSerializer<Any?>, RefTestTeam.members.serializableAnnotations)
        assertTrue(module.select(list) != ForeignKeyRenderer, "the list itself isn't one key")
        val element = list.elementContext(uuid)
        assertEquals<Renderer<*>>(ForeignKeyRenderer, module.select(element))
        assertTrue(element.fieldAnnotations.none { it.fqn.endsWith(".MaxSize") }, "@MaxSize limits the list, not each key")
    }
}
