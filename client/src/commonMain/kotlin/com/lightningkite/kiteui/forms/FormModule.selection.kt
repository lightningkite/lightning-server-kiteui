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
    chosen(context, candidates.candidates)?.let { return it as ViewRenderer<T> }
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

/** A registration that applies to a context, with the priority its renderer gives itself there. */
internal class Candidate(val registration: Registration, val priority: Float) {
    val renderer: Renderer<*> get() = registration.renderer
}

// The remembered choice while it is offered; else the first offered, which is the default.
private fun FormModule.chosen(context: RenderContext<*>, candidates: List<Candidate>): Renderer<*>? {
    val choice = remembered.state.get()[choiceKey(context)]
    val offered = offered(candidates)
    return offered.firstOrNull { it.id == choice } ?: offered.firstOrNull()
}

// [candidates] come highest priority first.  Where nothing plain applies, the best alternative is drawn; where only
// developer renderers apply, the best of them is, offered or not (Hex for a Byte, beside JSON).
internal fun FormModule.offered(candidates: List<Candidate>): List<Renderer<*>> {
    val plain = candidates.filter { it.registration.plain }
    val alternatives = candidates.filter { it.renderer.alternative && !it.renderer.developer }
    val developer = candidates.filter { it.renderer.developer }
    val shownDeveloper = if (offerDeveloperRenderers || (plain.isEmpty() && alternatives.isEmpty())) developer else emptyList()
    return (plain + alternatives + shownDeveloper).map { it.renderer }.distinctBy { it.id }
}

/** The candidates a view is chosen from, and the place they are registered at, which may be a fallback. */
internal class ViewCandidates(val place: Place, val candidates: List<Candidate>)

/**
 * The place's candidates, or else its fallback's: the first place in the chain where something plain applies, or
 * else where anything but [TypeMatch.anything] applies, or else (warning once) where it does.
 */
internal fun FormModule.viewCandidates(context: RenderContext<*>): ViewCandidates {
    val chain = generateSequence(context.place) { it.fallback }.toList()
    val byPlace = chain.associateWith { candidates(context, viewRegistrations[it].orEmpty(), ignoringNullability = true) }
    val place = chain.firstOrNull { place -> byPlace.getValue(place).any { it.registration.plain && it.registration.match != AnythingMatch } }
        ?: chain.firstOrNull { place -> byPlace.getValue(place).any { it.registration.match != AnythingMatch } }
        ?: chain.firstOrNull { byPlace.getValue(it).isNotEmpty() }
        ?: return ViewCandidates(context.place, emptyList())
    val candidates = byPlace.getValue(place)
    warnIfOnlyAnything(context, candidates)
    warnIfTied(context, "view at $place", candidates)
    return ViewCandidates(place, candidates)
}

/** Where [FormModule.options] for [context] are registered, which may be a fallback of its place. */
internal fun FormModule.drawnAt(context: RenderContext<*>): Place = viewCandidates(context.notNull()).place

internal fun FormModule.editCandidates(context: RenderContext<*>): List<Candidate> {
    val candidates = candidates(context, editRegistrations, ignoringNullability = false)
    warnIfOnlyAnything(context, candidates)
    warnIfTied(context, "edit", candidates)
    return candidates
}

// Highest priority first; the sort is stable, so among equals the first registered comes first.
private fun FormModule.candidates(context: RenderContext<*>, registrations: List<Registration>, ignoringNullability: Boolean): List<Candidate> =
    registrations
        .mapNotNull { registration ->
            if (!registration.matches(context, ignoringNullability)) null
            else priority(registration, context)?.let { Candidate(registration, it) }
        }
        .sortedByDescending { it.priority }

private fun Registration.matches(context: RenderContext<*>, ignoringNullability: Boolean): Boolean =
    (within == null || within.isSatisfiedBy(context.enclosing)) && match.accepts(context, ignoringNullability)

@Suppress("UNCHECKED_CAST")
private fun FormModule.priority(registration: Registration, context: RenderContext<*>): Float? =
    (registration.renderer as Renderer<Any?>).priority(context as RenderContext<Any?>, this)

// Whether a plain editor other than the record's fields takes [context], such as a coordinate's, a date range's or
// a sealed class's own editor: the one statement of "a single value, though a class", which the record's renderers
// read. It asks the registrations because an app makes a type single-valued just by registering an editor for it.
// The cheap tests come first: Fields.priority asks this very question.
internal fun FormModule.hasOwnEditor(context: RenderContext<*>): Boolean = editRegistrations.any { registration ->
    registration.renderer !is Fields && registration.match != AnythingMatch && registration.plain &&
        registration.matches(context, ignoringNullability = false) && priority(registration, context) != null
}

private fun FormModule.warnIfOnlyAnything(context: RenderContext<*>, candidates: List<Candidate>) {
    if (candidates.isEmpty() || candidates.any { it.registration.match != AnythingMatch }) return
    val type = context.serializer.descriptor.serialName
    val field = context.location?.path?.fields?.joinToString(".") { it.name }
    warnOnce("$type $field", "No renderer matches $type${field?.let { " at $it" } ?: ""}, so it is drawn by a catch-all renderer.")
}

// Registration order settles a tie, which nobody chose, so it is never silent.
private fun FormModule.warnIfTied(context: RenderContext<*>, drawing: String, candidates: List<Candidate>) {
    val drawnFrom = candidates.filter { it.registration.plain }
        .ifEmpty { candidates.filter { it.renderer.alternative && !it.renderer.developer } }
        .ifEmpty { candidates.filter { it.renderer.developer } }
        .distinctBy { it.renderer.id }
    if (drawnFrom.size < 2 || drawnFrom[0].priority != drawnFrom[1].priority) return
    val (first, second) = drawnFrom
    val type = context.serializer.descriptor.serialName
    // Marked as warned before explaining, since explaining selects again and so comes back here.
    if (!warned.add("tie $drawing $type")) return
    println(
        "WARN: ${first.renderer.id.raw} and ${second.renderer.id.raw} both have priority ${first.priority} to $drawing $type, " +
            "so ${first.renderer.id.raw}, registered first, is used. Give one a higher priority; the library's own " +
            "renderers stay within 0 to 2.\n" + explain(context)
    )
}

private fun FormModule.warnOnce(key: String, message: String) {
    if (warned.add(key)) println("WARN: $message")
}

/** Every renderer considered for this context and what became of it, for finding out why one was chosen. */
public fun FormModule.explain(context: RenderContext<*>): String {
    val shown = context.notNull()
    val type = context.serializer.descriptor.serialName
    val viewing = viewCandidates(shown)
    val viewed = viewRenderer(shown, viewing).id
    val lines = mutableListOf("Viewing $type at ${context.place}, remembered under ${choiceKey(shown).raw}:")
    for (place in generateSequence(context.place) { it.fallback }) {
        val used = place == viewing.place
        lines += "  at $place" + if (used) ", drawn from here:" else ":"
        lines += explained(shown, viewRegistrations[place].orEmpty(), ignoringNullability = true, offered = if (used) offered(viewing.candidates) else null, chosen = viewed)
    }
    lines += "Editing $type, remembered under ${choiceKey(context).raw}:"
    lines += explained(context, editRegistrations, ignoringNullability = false, offered = offered(editCandidates(context)), chosen = editRenderer(context).id)
    return lines.joinToString("\n")
}

// One line per registration: those that apply by descending priority, then those that don't. [offered] is null at a
// place that isn't drawn from.
private fun FormModule.explained(
    context: RenderContext<*>,
    registrations: List<Registration>,
    ignoringNullability: Boolean,
    offered: List<Renderer<*>>?,
    chosen: RendererId,
): List<String> {
    class Row(val id: String, val priority: Float?, val outcome: String)
    val rows = registrations.map { registration ->
        val renderer = registration.renderer
        val inside = registration.within == null || registration.within.isSatisfiedBy(context.enclosing)
        val matched = inside && registration.match.accepts(context, ignoringNullability)
        val priority = if (matched) priority(registration, context) else null
        val outcome = when {
            !inside -> "not applicable: outside its enclosure"
            !matched -> "not applicable: the match failed"
            priority == null -> "not applicable: priority is null"
            offered == null -> "applies, but not drawn from this place"
            renderer.id == chosen -> "chosen"
            offered.any { it.id == renderer.id } -> "offered"
            else -> "hidden"
        }
        val kind = if (renderer.developer) "developer, " else if (renderer.alternative) "alternative, " else ""
        Row(renderer.id.raw, priority, kind + outcome)
    }.sortedWith(compareBy({ it.priority == null }, { -(it.priority ?: 0f) }))
    val idWidth = rows.maxOfOrNull { it.id.length } ?: 0
    return rows.map { "    ${it.id.padEnd(idWidth)}  ${(it.priority?.toString() ?: "-").padEnd(4)}  ${it.outcome}" }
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
