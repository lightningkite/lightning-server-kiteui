@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.StructureKind
import kotlin.time.Instant

/**
 * What is known about a record, worked out from its schema.  Renderers read it; they hold no rules.  Only the rules
 * the forms already had fill it, so [code], [events], [amounts], [people] and [location] stay empty for now.
 */
internal data class RecordDescription<T>(
    val title: List<Optic<T, *>>,
    val code: Optic<T, *>?,
    val statuses: List<Optic<T, *>>,
    /** Nullable data classes holding an Instant. */
    val events: List<Optic<T, *>>,
    val amounts: List<Optic<T, *>>,
    val mainDate: Optic<T, *>?,
    val people: List<Optic<T, *>>,
    val parents: List<Optic<T, *>>,
    val location: Optic<T, *>?,
    val images: List<Optic<T, *>>,
    val longText: List<Optic<T, *>>,
    val bookkeeping: List<Optic<T, *>>,
)

private val corrections = mutableMapOf<String, RecordDescription<*>>()

/** An app's correction of what [describe] works out for [serializer]'s records. */
internal fun <T> describe(serializer: KSerializer<T>, description: RecordDescription<T>) {
    corrections[serializer.descriptor.serialName] = description
}

@Suppress("UNCHECKED_CAST")
internal fun <T> describe(serializer: KSerializer<T>): RecordDescription<T> {
    corrections[serializer.descriptor.serialName]?.let { return it as RecordDescription<T> }
    val fields = serializer.fields.orEmpty().toList()
    val owner = serializer.descriptor.serialName
    return RecordDescription(
        title = serializer.defaultTitleFields(),
        code = null,
        statuses = fields.filter { it.isStatus },
        events = emptyList(),
        amounts = emptyList(),
        mainDate = fields.find {
            !it.serializer.descriptor.isNullable && it.serializer.descriptor.serialNameFQN() == Instant.serializer().descriptor.serialName
        },
        people = emptyList(),
        // A record's own `_id` references the record itself; a list of references isn't a parent.
        parents = fields.filter { field ->
            val type = field.serializer.nullElement() ?: field.serializer
            val referenced = referencedTypeName(RenderContext(type, field.serializableAnnotations))
            referenced != null && referenced != owner && type.descriptor.kind != StructureKind.LIST
        },
        location = null,
        images = fields.filter { (it.serializer.nullElement() ?: it.serializer).descriptor.serialName == ServerFile.serializer().descriptor.serialName },
        longText = fields.filter { field -> field.serializableAnnotations.any { it.fqn == Annotations.Multiline } },
        bookkeeping = fields.filter { field -> field.name == "_id" || field.serializableAnnotations.any { it.fqn == Annotations.Denormalized } },
    )
}
