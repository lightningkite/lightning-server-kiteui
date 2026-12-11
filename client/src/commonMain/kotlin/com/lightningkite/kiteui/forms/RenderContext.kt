@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.core.Reactive
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.ListElementsOptic
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.SetElementsOptic
import com.lightningkite.services.database.optics.notNull
import com.lightningkite.services.database.SerializableAnnotationValue
import com.lightningkite.services.database.serializableAnnotations
import com.lightningkite.services.database.listElement
import com.lightningkite.services.database.nullElement
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer

/** What a renderer is asked to draw: the type, where it is drawn, and what it sits in. */
public data class RenderContext<T>(
    val serializer: KSerializer<T>,
    /** The annotations on the field holding the value; empty for a value that isn't a field's. */
    val fieldAnnotations: List<SerializableAnnotation> = emptyList(),
    /** Where this value sits in the record being edited; null for a standalone value. */
    val location: FieldLocation<*>? = null,
    val place: Place = Place.Block,
    /**
     * What this drawing sits in, outermost first.  The module adds the renderer it hands a context to, at the place
     * whose registration it was chosen from, so a renderer's parts are inside it.
     */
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

/** One step of where a drawing sits: a place, and the renderer chosen there. */
public data class Enclosure(val place: Place, val renderer: RendererId? = null)

internal fun Enclosure.isSatisfiedBy(enclosing: List<Enclosure>): Boolean =
    enclosing.any { it.place == place && (renderer == null || it.renderer == renderer) }

/**
 * The context for a part of what this context draws, such as a field of a record or an item of a list: its own type,
 * place, location, annotations and label, inside everything this one is inside.  The route stays behind: it names
 * the page's collection, not its parts.
 */
internal fun <C> RenderContext<*>.child(
    serializer: KSerializer<C>,
    place: Place,
    location: FieldLocation<*>?,
    fieldAnnotations: List<SerializableAnnotation> = emptyList(),
    label: String? = null,
): RenderContext<C> = RenderContext(serializer, fieldAnnotations, location, place, enclosing, label = label)

/**
 * The context for each element of this collection, drawn at [place].  A reference on a collection field says what each
 * element points at, so it carries over; every other field annotation (@MaxSize, @Description, ...) describes the
 * collection and stays.
 */
@Suppress("UNCHECKED_CAST")
internal fun RenderContext<*>.elementContext(place: Place): RenderContext<Any?> = child(
    serializer.listElement() as KSerializer<Any?>,
    place,
    location?.elements(isSet = serializer.descriptor.isSet),
    fieldAnnotations.filter { it.fqn == Annotations.References || it.fqn == Annotations.MultipleReferences },
)

/** Each collection as its elements' texts joined with "; ", from one [FormModule.exportTexts] call for every row's elements. */
internal suspend fun RenderContext<*>.exportElements(values: List<Collection<Any?>>, module: FormModule): List<String> {
    val element = elementContext(Place.Line)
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
internal fun <R> FieldLocation<R>.child(path: Optic<*, *>): FieldLocation<R> =
    FieldLocation(record, (this.path as Optic<R, Any?>) + (path as Optic<Any?, Any?>))

/** The value here once it isn't null. */
@Suppress("UNCHECKED_CAST")
internal fun <R> FieldLocation<R>.notNull(): FieldLocation<R> = FieldLocation(record, (path as Optic<R, Any?>).notNull)

/** Any element of the collection here. */
@Suppress("UNCHECKED_CAST")
internal fun <R> FieldLocation<R>.elements(isSet: Boolean): FieldLocation<R> = FieldLocation(
    record,
    if (isSet) SetElementsOptic(path as Optic<R, Set<Any?>>) else ListElementsOptic(path as Optic<R, List<Any?>>),
)
