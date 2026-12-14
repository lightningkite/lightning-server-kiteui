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
import kotlinx.serialization.descriptors.SerialKind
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
    /** Offered only when [FormModule.offerDeveloperRenderers] is on; never the default. */
    public val developer: Boolean get() = false
    /** Draws its own label, like a checkbox or an "Add…" section, so the parent adds none. */
    public val drawsLabel: Boolean get() = false
    /** The width this wants when packed into a table column or a row of fields. Used only to arrange, never to pick a renderer. */
    public fun width(context: RenderContext<T>, module: FormModule): Dimension? = null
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

/**
 * When a renderer applies and how strongly. Every condition given must hold; a null condition is not checked.
 * The registration with the highest [priority] among those that apply is the default; the rest are offered in
 * priority order. The library's own registrations use priorities from 0 to 2, so an app that wants to replace one
 * uses a priority above 2; something meant to be offered but not chosen by default uses a low priority (under 0.5).
 */
public data class RendererMatch<T>(
    /** This one field of this one model, wherever the model is drawn. */
    val specificField: Optic<*, T>? = null,
    /** The field or its type carries all of these. */
    val requireAnnotations: Set<KClass<out Annotation>>? = null,
    /** As [requireAnnotations], by fully qualified name, for an annotation that has no instance here (a server's schema). */
    val requireAnnotationNames: Set<String>? = null,
    /** The type is one of these kinds. */
    val requireKinds: Set<SerialKind>? = null,
    /** The type's serial name is one of these. */
    val requireSerialName: Set<String>? = null,
    /** Whether the type must be nullable or must not be; null accepts either. Viewing ignores it. */
    val requireNullable: Boolean? = null,
    /** Anything else. Checked last. */
    val requireOther: ((RenderContext<*>, FormModule) -> Boolean)? = null,
    val priority: Double = 1.0,
) {
    // Cheapest first: requireOther may ask the module about other registrations.
    internal fun matches(context: RenderContext<*>, module: FormModule, ignoringNullability: Boolean): Boolean {
        val descriptor = context.serializer.descriptor
        if (requireNullable != null && !ignoringNullability && descriptor.isNullable != requireNullable) return false
        if (requireKinds != null && descriptor.kind !in requireKinds) return false
        if (requireSerialName != null && descriptor.nonNullOriginal.serialNameFQN() !in requireSerialName) return false
        if (specificField != null) {
            if (context.location?.path?.fields?.takeLast(specificField.fields.size) != specificField.fields) return false
            // An item of a list field, or one option of a sealed field, sits at the field without being its value.
            if (specificField.serializer.descriptor.nonNullOriginal.serialName != descriptor.nonNullOriginal.serialName) return false
        }
        if (requireAnnotationNames != null && !requireAnnotationNames.all { context.hasAnnotation(it) }) return false
        if (requireAnnotations != null) {
            val annotations = descriptor.annotations + context.fieldAnnotations.mapNotNull { it.toAnnotationOrNull() }
            if (!requireAnnotations.all { required -> annotations.any { required.isInstance(it) } }) return false
        }
        if (requireOther != null && !requireOther(context, module)) return false
        return true
    }

    /** The conditions this checks, for reading; empty for a match that takes anything. */
    internal fun conditions(): List<String> = listOfNotNull(
        specificField?.let { "field " + it.fields.joinToString(".") { field -> field.name } },
        requireAnnotations?.let { "annotated " + it.joinToString(" and ") { annotation -> "@${annotation.simpleName}" } },
        requireAnnotationNames?.let { "annotated " + it.joinToString(" and ") { name -> "@$name" } },
        requireKinds?.let { "kind " + it.joinToString(" or ") },
        requireSerialName?.let { it.joinToString(" or ") },
        requireNullable?.let { if (it) "nullable" else "not nullable" },
        requireOther?.let { "other" },
    )

    public companion object {
        /** One type by its serial name, the way a server's description of the same type is named. */
        public fun <T> type(serializer: KSerializer<T>, priority: Double = 1.0): RendererMatch<T> = RendererMatch(
            requireSerialName = setOf(serializer.descriptor.nonNullOriginal.serialNameFQN()),
            // So type(X.serializer()) edits only an X, and type(X.serializer().nullable) only an X?.
            requireNullable = serializer.descriptor.isNullable,
            priority = priority,
        )
    }
}

