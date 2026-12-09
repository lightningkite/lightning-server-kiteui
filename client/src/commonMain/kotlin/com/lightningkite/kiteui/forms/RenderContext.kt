@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Reactive
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.SerializableAnnotationValue
import com.lightningkite.services.database.serializableAnnotations
import com.lightningkite.services.database.listElement
import com.lightningkite.services.database.nullElement
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer

/**
 * Context for rendering a value, containing the serializer and combined annotations.
 *
 * Annotations come from two sources:
 * - Type-level: annotations on the class/type itself (from serializer.descriptor.annotations)
 * - Field-level: annotations on the property when rendering a field (from parent's getElementAnnotations)
 *
 * Field annotations take precedence when both are present (checked first in allAnnotations).
 *
 * @param T The type being rendered
 * @property serializer The kotlinx.serialization serializer for the type
 * @property fieldAnnotations Annotations from the field declaration (empty if rendering a top-level value)
 */
public data class RenderContext<T>(
    val serializer: KSerializer<T>,
    val fieldAnnotations: List<SerializableAnnotation> = emptyList(),
    /** Where this value sits in the record being edited; null for a standalone value. */
    val location: FieldLocation<*>? = null,
    val place: Place = Place.Block,
    /** What this drawing sits in, outermost first. */
    val enclosing: List<Enclosure> = emptyList(),
    /** The page, for remembering a collection's view. */
    val route: String? = null,
    /** The label the parent would draw, for a renderer that [Renderer.drawsLabel]. */
    val label: String? = null,
    /** The explanation shown beside [label]. */
    val description: String? = null,
) {
    /** Annotations declared on the type itself */
    val typeAnnotations: List<SerializableAnnotation>
        get() = serializer.serializableAnnotations

    /** All annotations, field-level first (higher precedence) then type-level */
    val allAnnotations: List<SerializableAnnotation>
        get() = fieldAnnotations + typeAnnotations

    /** Check if any annotation (field or type) has the given fully-qualified name */
    public fun hasAnnotation(fqn: String): Boolean =
        allAnnotations.any { it.fqn == fqn }

    /** Get the first annotation with the given FQN, or null if not found */
    public fun annotation(fqn: String): SerializableAnnotation? =
        allAnnotations.firstOrNull { it.fqn == fqn }

    /** Get a string value from an annotation parameter */
    public fun annotationString(fqn: String, param: String = "value"): String? =
        annotation(fqn)?.values?.get(param)?.let { it as? SerializableAnnotationValue.StringValue }?.value

    /** Get an int value from an annotation parameter */
    public fun annotationInt(fqn: String, param: String = "value"): Int? =
        annotation(fqn)?.values?.get(param)?.let { it as? SerializableAnnotationValue.IntValue }?.value

    /** Get a boolean value from an annotation parameter */
    public fun annotationBoolean(fqn: String, param: String = "value"): Boolean? =
        annotation(fqn)?.values?.get(param)?.let { it as? SerializableAnnotationValue.BooleanValue }?.value
}

/**
 * The context for one element of this collection.  A reference on a collection field says what each element points
 * at, so it carries over; every other field annotation (@MaxSize, @Description, ...) describes the collection and stays.
 */
internal fun RenderContext<*>.elementContext(elementSerializer: KSerializer<Any?>): RenderContext<Any?> =
    RenderContext(elementSerializer, fieldAnnotations.filter { it.fqn == Annotations.References || it.fqn == Annotations.MultipleReferences })

/** Each collection as its elements' texts joined with "; ", from one [FormModule.exportTexts] call for every row's elements. */
@Suppress("UNCHECKED_CAST")
internal suspend fun RenderContext<*>.exportElements(values: List<Collection<Any?>>, module: FormModule): List<String> {
    val element = elementContext(serializer.listElement() as KSerializer<Any?>)
    val texts = module.exportTexts(element, values.flatten()).iterator()
    return values.map { row -> row.joinToString("; ") { texts.next() } }
}

/** The context for the value here once it isn't null; this context itself when it can't be null. */
@Suppress("UNCHECKED_CAST")
internal fun RenderContext<*>.notNull(): RenderContext<Any?> {
    val inner = serializer.nullElement() as KSerializer<Any?>? ?: return this as RenderContext<Any?>
    return (this as RenderContext<Any?>).copy(serializer = inner, location = location?.notNull())
}

public class FieldLocation<R>(public val record: Reactive<R>, public val path: Optic<R, *>)

@Suppress("UNCHECKED_CAST")
internal fun <R> FieldLocation<R>.child(field: Field<*, *>): FieldLocation<R> =
    FieldLocation(record, (path as Optic<R, Any?>) + (field as Field<Any?, Any?>))

/** The value here once it isn't null. */
@Suppress("UNCHECKED_CAST")
internal fun <R> FieldLocation<R>.notNull(): FieldLocation<R> = FieldLocation(record, (path as Optic<R, Any?>).notNull)
