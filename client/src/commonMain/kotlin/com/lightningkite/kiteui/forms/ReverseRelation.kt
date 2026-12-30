@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.SerializableAnnotationValue
import com.lightningkite.services.database.listElement
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.serializableAnnotations
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind

/** A field on [type] that points at another type, seen from that other side: the records of [type] pointing at one of it. */
public class ReverseRelation<T : HasId<ID>, ID : Comparable<ID>>(
    /**
     * The field's @Reverse name if given, else [type]'s plural name, after the field's name when [type] has several
     * fields pointing at the same type and this one isn't named after it.
     */
    public val name: String,
    public val type: TypeInfo<T, ID>,
    public val field: Optic<T, *>,
) {
    /** Matches the records whose [field] points at [id]. */
    @Suppress("UNCHECKED_CAST")
    public fun condition(id: Comparable<*>): Condition<T> {
        val pointsAt = Condition.Equal<Any?>(id)
        val matches: Condition<*> = when {
            !field.serializer.isCollection() -> pointsAt
            field.serializer.descriptor.isNullable -> Condition.IfNotNull(Condition.CollectionAnyElements<Collection<Any?>, Any?>(pointsAt))
            else -> Condition.CollectionAnyElements<Collection<Any?>, Any?>(pointsAt)
        }
        return (field as Optic<T, Any?>).mapCondition(matches as Condition<Any?>)
    }
}

/** Every field, on any known type, that references [typeName]. */
public fun FormModule.reverseRelations(typeName: String): List<ReverseRelation<*, *>> =
    types.flatMap { relationsFrom(it, typeName) }

private fun <T : HasId<ID>, ID : Comparable<ID>> FormModule.relationsFrom(type: TypeInfo<T, ID>, typeName: String): List<ReverseRelation<T, ID>> {
    val ownTypeName = type.serializer.descriptor.serialName
    val models = type.serializer.displayName.pluralize()
    val givenNames = type.serializer.fields.orEmpty().mapNotNull { field ->
        val annotations = field.serializableAnnotations + field.elementAnnotations()
        val reference = annotations.firstOrNull { it.fqn == Annotations.References || it.fqn == Annotations.MultipleReferences }
            ?: return@mapNotNull null
        val where = "$ownTypeName.${field.name}"
        val targetName = (reference.values["references"] as? SerializableAnnotationValue.ClassValue)?.fqn
        if (targetName == null) {
            println("WARN: Could not read what $where references; it is not listed as a relation.")
            return@mapNotNull null
        }
        // A typed ID names its own type; on the record's own _id that is the record itself, not a relation.
        if (field.name == "_id" && targetName == ownTypeName) return@mapNotNull null
        if (typeInfo(targetName) == null) {
            println("WARN: $where references $targetName, which is not a known type; it is not listed as a relation.")
            return@mapNotNull null
        }
        if (targetName != typeName) return@mapNotNull null
        if ((field.serializer.nullElement() ?: field.serializer).descriptor.kind == StructureKind.MAP) {
            println("WARN: $where is a map, whose references can't be matched; it is not listed as a relation.")
            return@mapNotNull null
        }
        val givenName = annotations.stringValue(REVERSE_FQN, "name")
            ?: reference.values["reverseName"].let { it as? SerializableAnnotationValue.StringValue }?.value?.takeIf { it.isNotEmpty() }
        field to givenName
    }
    val targetDisplayName = typeInfo(typeName)?.serializer?.displayName
    return givenNames.map { (field, givenName) ->
        val name = givenName
            ?: if (givenNames.size == 1 || field.displayName == targetDisplayName) models else "${field.displayName} – $models"
        ReverseRelation(name, type, field)
    }
}

private const val REVERSE_FQN = "com.lightningkite.services.data.Reverse"

private fun List<SerializableAnnotation>.stringValue(fqn: String, key: String): String? =
    firstOrNull { it.fqn == fqn }?.values?.get(key)?.let { it as? SerializableAnnotationValue.StringValue }?.value

private fun KSerializer<*>.isCollection(): Boolean = (nullElement() ?: this).descriptor.kind == StructureKind.LIST

/**
 * The annotations of a collection field's element type, where a typed ID declares what it references.  [Field]'s own
 * annotations include its type's, but not its elements'.
 */
private fun Field<*, *>.elementAnnotations(): List<SerializableAnnotation> {
    val element = (serializer.nullElement() ?: serializer).listElement() ?: return emptyList()
    // The admin's virtual types resolve a typed ID to the type it wraps, so its annotations are only in the registry.
    val virtual = (this as? Field.FromVirtualField)?.let { field ->
        field.source.type.arguments.firstOrNull()?.let { field.registry.virtualTypes[it.serialName]?.annotations }
    }
    return (element.nullElement() ?: element).serializableAnnotations + virtual.orEmpty()
}
