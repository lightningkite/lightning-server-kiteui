@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.forms.FormModule.Registration
import com.lightningkite.kiteui.models.Dimension
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.nonNullOriginal

internal fun <T> FormModule.viewRenderer(context: RenderContext<T>): ViewRenderer<T> = viewRenderer(context, viewCandidates(context))

// Where nothing is registered at all (defaults() wasn't called, or a place it never reaches), JSON shows what is
// there rather than nothing, and the warning says so.
@Suppress("UNCHECKED_CAST")
internal fun <T> FormModule.viewRenderer(context: RenderContext<T>, candidates: ViewCandidates): ViewRenderer<T> {
    chosen(context, candidates.registrations)?.let { return it as ViewRenderer<T> }
    val type = context.serializer.descriptor.serialName
    warnOnce("view $type ${context.place}", "Nothing is registered to view $type at ${context.place} or the places it falls back to, so it is drawn as JSON. Was defaults() called?")
    return JsonText as ViewRenderer<T>
}

@Suppress("UNCHECKED_CAST")
internal fun <T> FormModule.editRenderer(context: RenderContext<T>): EditRenderer<T> {
    chosen(context, editCandidates(context))?.let { return it as EditRenderer<T> }
    val type = context.serializer.descriptor.serialName
    warnOnce("edit $type", "Nothing is registered to edit $type, so it is edited as JSON. Was defaults() called?")
    return JsonText as EditRenderer<T>
}

/** The width [context]'s editor wants; null for the whole width.  A view's width is for a table column. */
internal fun <T> FormModule.width(context: RenderContext<T>): Dimension? = editRenderer(context).width(context, this)

// The remembered choice; else the default; or where only alternatives apply, the first of them.
private fun FormModule.chosen(context: RenderContext<*>, candidates: List<Registration>): Renderer<*>? {
    val choice = remembered.state.get()[choiceKey(context)]
    val offered = offered(candidates)
    return offered.firstOrNull { it.id == choice } ?: defaultOf(candidates)?.renderer ?: offered.firstOrNull()
}

// A developer renderer is the default only when nothing plain applies, since `TypeMatch.anything` (JSON) is always beside it.
private fun defaultOf(candidates: List<Registration>): Registration? =
    candidates.firstOrNull { it.plain } ?: candidates.firstOrNull { it.renderer.developer }

internal fun FormModule.offered(candidates: List<Registration>): List<Renderer<*>> {
    val default = defaultOf(candidates) ?: return candidates.filter { it.renderer.alternative }.map { it.renderer }.distinct()
    val level = default.match.specificity
    val plain = candidates.filter { it.plain && (it.match.specificity == level || (it.library && it.match.specificity > level)) }
    val alternatives = candidates.filter { it.renderer.alternative && !it.renderer.developer }
    val developer = if (offerDeveloperRenderers) candidates.filter { it.renderer.developer } else emptyList()
    return (listOf(default) + plain + alternatives + developer).map { it.renderer }.distinct()
}

/** The registrations a view is chosen from, and the place they are registered at, which may be a fallback. */
internal class ViewCandidates(val place: Place, val registrations: List<Registration>)

/**
 * The place's candidates, or else its fallback's: the first place in the chain where something plain applies, or
 * else where anything but [TypeMatch.anything] applies, or else (warning once) where it does.
 */
internal fun FormModule.viewCandidates(context: RenderContext<*>): ViewCandidates {
    val chain = generateSequence(context.place) { it.fallback }.toList()
    val byPlace = chain.associateWith { candidates(context, viewRegistrations[it].orEmpty(), ignoringNullability = true) }
    val place = chain.firstOrNull { place -> byPlace.getValue(place).any { it.plain && it.match != AnythingMatch } }
        ?: chain.firstOrNull { place -> byPlace.getValue(place).any { it.match != AnythingMatch } }
        ?: chain.firstOrNull { byPlace.getValue(it).isNotEmpty() }
        ?: return ViewCandidates(context.place, emptyList())
    val registrations = byPlace.getValue(place)
    warnIfOnlyAnything(context, registrations)
    return ViewCandidates(place, registrations)
}

/** Where [FormModule.options] for [context] are registered, which may be a fallback of its place. */
internal fun FormModule.drawnAt(context: RenderContext<*>): Place = viewCandidates(context.notNull()).place

internal fun FormModule.editCandidates(context: RenderContext<*>): List<Registration> {
    val candidates = candidates(context, editRegistrations, ignoringNullability = false)
    warnIfOnlyAnything(context, candidates)
    return candidates
}

private fun FormModule.candidates(context: RenderContext<*>, registrations: List<Registration>, ignoringNullability: Boolean): List<Registration> =
    // Reversed so that, the sort being stable, a later registration comes first among equals.
    registrations.asReversed()
        .filter { applies(it, context, ignoringNullability) }
        .sortedWith(compareBy({ it.within == null }, { it.match.specificity }))

@Suppress("UNCHECKED_CAST")
private fun FormModule.applies(registration: Registration, context: RenderContext<*>, ignoringNullability: Boolean): Boolean =
    (registration.within == null || registration.within.isSatisfiedBy(context.enclosing)) &&
        registration.match.accepts(context, ignoringNullability) &&
        (registration.renderer as Renderer<Any?>).fits(context as RenderContext<Any?>, this)

// Whether a plain editor other than the record's fields takes [context], such as a coordinate's, a date range's or
// a sealed class's own editor: the one statement of "a single value, though a class", which the record's renderers
// read. It asks the registrations because an app makes a type single-valued just by registering an editor for it.
// The cheap tests come first: Fields.fits asks this very question.
internal fun FormModule.hasOwnEditor(context: RenderContext<*>): Boolean = editRegistrations.any { registration ->
    registration.renderer !is Fields && registration.match != AnythingMatch && registration.plain &&
        applies(registration, context, ignoringNullability = false)
}

private fun FormModule.warnIfOnlyAnything(context: RenderContext<*>, candidates: List<Registration>) {
    if (candidates.isEmpty() || candidates.any { it.match != AnythingMatch }) return
    val type = context.serializer.descriptor.serialName
    val field = context.location?.path?.fields?.joinToString(".") { it.name }
    warnOnce("$type $field", "No renderer matches $type${field?.let { " at $it" } ?: ""}, so it is drawn by a catch-all renderer.")
}

private fun FormModule.warnOnce(key: String, message: String) {
    if (warnedUnmatched.add(key)) println("WARN: $message")
}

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
