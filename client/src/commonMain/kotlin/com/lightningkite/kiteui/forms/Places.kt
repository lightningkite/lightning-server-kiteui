@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.optics.Optic
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.nonNullOriginal
import kotlin.jvm.JvmInline
import kotlin.reflect.KClass

/** Where something is drawn. Closed: the library owns the list. A place with nothing registered uses its [fallback]. */
public enum class Place(public val fallback: Place?) {
    /** One line: a table cell, a fact on a card, a chip. */
    Line(null),
    /** A value in full on a detail page. */
    Block(Line),
    /** The heading a record is known by. */
    Title(Line),
    /** A record boxed in a list, on a board, beside a map. */
    Card(Line),
    /** A record as a page. */
    Detail(Block),
    /** A collection inside a detail page.  Anything else asked for here, such as a set of words, reads as a Block. */
    Section(Block),
    /** A collection filling a page. */
    Page(Section),
}

/** A renderer's stable identity: what is remembered and what `within` refers to. Never shown. */
@Serializable
@JvmInline
public value class RendererId(public val raw: String)

/** What a remembered choice is stored under. Built by the module; opaque to the app, which persists it. */
@Serializable
@JvmInline
public value class ChoiceKey(public val raw: String)

public interface Renderer<T> {
    /** Stable, such as "calendar". */
    public val id: RendererId
    /** Shown in the switcher; free to reword. */
    public val name: String
    /** One sentence: what this option is for. */
    public val intent: String
    /** Offered, never the default. */
    public val alternative: Boolean get() = false
    /** Offered only when [FormModule.offerDeveloperRenderers] is on; never the default. */
    public val developer: Boolean get() = false
    /** Draws its own label, like a checkbox or an "Add…" section, so the parent adds none. */
    public val drawsLabel: Boolean get() = false
    /** The width this wants when packed into a table column or a row of fields. Used only to arrange, never to pick a renderer. */
    public fun width(context: RenderContext<T>, module: FormModule): Dimension? = null
    public fun fits(context: RenderContext<T>, module: FormModule): Boolean = true
}

public interface ViewRenderer<T> : Renderer<T> {
    /** What an absent value reads as here ("Not rated"). */
    public fun empty(context: RenderContext<T>): String? = null

    /**
     * One spreadsheet cell per value, in order, as a person would type it.  Called once for a whole column, so a lookup
     * can cover every row at once.  Taken from the renderer chosen at [Place.Line]; never given a null.
     */
    public suspend fun exportTexts(context: RenderContext<T>, values: List<T>, module: FormModule): List<String> =
        values.map { it.toString() }

    context(module: FormModule)
    public fun ElementWriter.CanAddTheme.view(context: RenderContext<T>, value: Reactive<T>)
}

public interface EditRenderer<T> : Renderer<T> {
    context(module: FormModule)
    public fun ElementWriter.CanAddTheme.edit(context: RenderContext<T>, value: MutableValidated<T>)
}

/** What a renderer applies to. The builders are listed most specific first; that order is the priority. */
public sealed class TypeMatch<T> {
    /**
     * Lower is more specific.  A more specific match wins whatever order things were registered in, and it decides
     * which other renderers the switcher offers beside the default.
     */
    internal abstract val specificity: Int

    /**
     * Viewing ignores nullability, so a renderer for `T` draws a `T?` too.  Editing doesn't:
     * `TypeMatch.exactly(X.serializer())` edits only `X`, and `TypeMatch.exactly(X.serializer().nullable)` only `X?`.
     */
    internal abstract fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean

    public companion object {
        /** One field of one model, wherever that model is drawn. */
        public fun <R, T> field(path: Optic<R, T>): TypeMatch<T> {
            require(path.fields.isNotEmpty()) { "field() needs a path through at least one field, not $path" }
            return FieldMatch(path)
        }

        /** [type], where the field or the type carries [annotation]. */
        public fun <T> annotated(annotation: KClass<out Annotation>, type: TypeMatch<T>): TypeMatch<T> = AnnotatedMatch(annotation, type)

        // For an annotation whose serializable form can't be rebuilt into an instance, such as @References (its KClass
        // value is stored as a serial name), so the KClass form never matches it on a field.
        internal fun <T> annotated(fqn: String, type: TypeMatch<T>): TypeMatch<T> = AnnotatedByNameMatch(fqn, type)

        /** One type, such as Rating, by its serial name, so a server's description of the same type matches too. */
        public fun <T> exactly(serializer: KSerializer<T>): TypeMatch<T> = ExactMatch(serializer.descriptor)

        /** Any type whose descriptor passes [test], such as an address or a week of days. [name] is for reading only. */
        public fun shape(name: String, test: (SerialDescriptor) -> Boolean): TypeMatch<Any?> = ShapeMatch(name, test)

        /** Any type of these kinds, such as ENUM, CLASS or LIST. */
        public fun kind(vararg kinds: SerialKind): TypeMatch<Any?> = KindMatch(kinds.toSet())

        /** Every type: the last resort. */
        public val anything: TypeMatch<Any?> get() = AnythingMatch
    }
}

private fun RenderContext<*>.descriptor(ignoringNullability: Boolean): SerialDescriptor =
    serializer.descriptor.let { if (ignoringNullability) it.nonNullOriginal else it }

internal class FieldMatch<T>(val path: Optic<*, T>) : TypeMatch<T>() {
    override val specificity: Int get() = 0

    // The type too: an item of a list field, or one option of a sealed field, sits at the field without being its value.
    override fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean =
        context.location?.path?.fields?.takeLast(path.fields.size) == path.fields &&
            path.serializer.descriptor.nonNullOriginal.serialName == context.serializer.descriptor.nonNullOriginal.serialName
}

internal class AnnotatedMatch<T>(val annotation: KClass<out Annotation>, val type: TypeMatch<T>) : TypeMatch<T>() {
    // Whatever it wraps, as [AnnotatedByNameMatch].
    override val specificity: Int get() = 1

    override fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean {
        val annotations = context.descriptor(ignoringNullability).annotations + context.fieldAnnotations.mapNotNull { it.toAnnotationOrNull() }
        return type.accepts(context, ignoringNullability) && annotations.any { annotation.isInstance(it) }
    }
}

internal class AnnotatedByNameMatch<T>(val fqn: String, val type: TypeMatch<T>) : TypeMatch<T>() {
    // Whatever it wraps, so the reference renderer, annotated(References, anything), beats an id type's own exactly().
    override val specificity: Int get() = 1

    override fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean =
        type.accepts(context, ignoringNullability) && context.hasAnnotation(fqn)
}

internal class ExactMatch<T>(val descriptor: SerialDescriptor) : TypeMatch<T>() {
    override val specificity: Int get() = 2

    override fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean {
        val expected = if (ignoringNullability) descriptor.nonNullOriginal else descriptor
        return context.descriptor(ignoringNullability).serialNameFQN() == expected.serialNameFQN()
    }
}

internal class ShapeMatch(val name: String, val test: (SerialDescriptor) -> Boolean) : TypeMatch<Any?>() {
    override val specificity: Int get() = 3

    override fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean = test(context.descriptor(ignoringNullability))
}

internal class KindMatch(val kinds: Set<SerialKind>) : TypeMatch<Any?>() {
    override val specificity: Int get() = 4

    override fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean = context.descriptor(ignoringNullability).kind in kinds
}

internal object AnythingMatch : TypeMatch<Any?>() {
    override val specificity: Int get() = 5

    override fun accepts(context: RenderContext<*>, ignoringNullability: Boolean): Boolean = true
}

/** One step of where a drawing sits: a place, and the renderer chosen there. */
public data class Enclosure(val place: Place, val renderer: RendererId? = null)

internal fun Enclosure.isSatisfiedBy(enclosing: List<Enclosure>): Boolean =
    enclosing.any { it.place == place && (renderer == null || it.renderer == renderer) }

internal fun FormModule.choiceKey(context: RenderContext<*>): ChoiceKey {
    val type = context.serializer.descriptor.nonNullOriginal
    val fields = context.location?.path?.fields.orEmpty()
    val owner = fields.firstOrNull()?.ownerSerialName()
    // A part of the field's value, such as an item of a list field or an option of a sealed one, is located at the
    // field too, so its type tells it apart.
    val part = fields.lastOrNull()?.serializer?.descriptor?.nonNullOriginal?.serialName
        ?.takeIf { it != type.serialName }?.let { "/${type.serialName}" } ?: ""
    val enclosingRenderer = context.enclosing.lastOrNull { it.renderer != null }?.renderer
    if (fields.isNotEmpty() && owner == null && warnedUnknownOwners.add("${context.place} ${fields.first().name}")) {
        println("WARN: The model declaring ${fields.first().name} is not known, so a choice of its renderer at ${context.place} is shared by every ${type.serialName}.")
    }
    val subject = when {
        (context.place == Place.Page || context.place == Place.Section) && context.route != null && type.kind == StructureKind.LIST ->
            "${type.getElementDescriptor(0).nonNullOriginal.serialName}@${context.route}"
        owner != null -> "$owner.${fields.joinToString(".") { it.name }}$part"
        enclosingRenderer != null -> "${type.serialName}/${enclosingRenderer.raw}"
        else -> type.serialName
    }
    return ChoiceKey("${context.place.name}:$subject")
}
