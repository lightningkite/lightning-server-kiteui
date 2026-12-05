package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.optics.lens
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.Issue
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.lensing.validation.auditReactive
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.reportReactive
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.services.database.VirtualInstance
import com.lightningkite.services.database.VirtualStruct
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.validation.AnnotationValidators
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer

/** One labeled field: an editor when editable, a view when read-only, nothing when hidden. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.field(
    on: MutableValidated<T>,
    path: Optic<T, *>,
    label: String = path.fields.last().displayName,
) {
    editableField(form, on, FormField(path, label, FieldLocation(on, path), path.ownerSerialName()))
}

/** The same field, read-only. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.field(
    on: Reactive<T>,
    path: Optic<T, *>,
    label: String = path.fields.last().displayName,
) {
    readOnlyField(form, on, FormField(path, label, FieldLocation(on, path), path.ownerSerialName()))
}

/** Several fields stacked, with @Group members sharing a row when they fit (today's layout). */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.fields(on: MutableValidated<T>, paths: List<Optic<T, *>>) {
    val fields = paths.map { FormField(it, it.fields.last().displayName, FieldLocation(on, it), it.ownerSerialName()) }
    fieldRows(form, fields) { editableField(form, on, it) }
}

context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.fields(on: Reactive<T>, paths: List<Optic<T, *>>) {
    val fields = paths.map { FormField(it, it.fields.last().displayName, FieldLocation(on, it), it.ownerSerialName()) }
    fieldRows(form, fields) { readOnlyField(form, on, it) }
}

/**
 * A field of [T] with everything needed to render it.
 *
 * [ownerSerialName] is the type declaring the field; an `_id` that references that same type is the record's own key,
 * not a foreign key.
 */
internal class FormField<T>(
    val path: Optic<T, *>,
    val label: String,
    val location: FieldLocation<*>,
    ownerSerialName: String?,
) {
    val leaf: Field<*, *> = path.fields.last()
    val context: RenderContext<Any?> = RenderContext(
        path.readSerializer,
        if (ownerSerialName == null) leaf.serializableAnnotations else leaf.serializableAnnotationsWithPkAnnotationIfId(ownerSerialName),
        location,
    )
}

// A virtual field (the admin's) doesn't know its owner, so it is found as the registered struct holding that very field.
@OptIn(InternalSerializationApi::class)
internal fun Optic<*, *>.ownerSerialName(): String? = when (val leaf = fields.last()) {
    is Field.Generated<*, *> -> leaf.parent.descriptor.serialName
    is Field.FromVirtualField -> leaf.registry.virtualTypes.values
        .firstOrNull { type -> type is VirtualStruct && type.fields.any { it === leaf.source } }
        ?.serialName
    else -> null
}

@Suppress("UNCHECKED_CAST")
private fun FormModule.visibilityAt(location: FieldLocation<*>): Reactive<FieldVisibility> {
    val typed = location as FieldLocation<Any?>
    return visibility(typed.record, typed.path)
}

@Suppress("UNCHECKED_CAST")
private fun FormModule.limitedToIssueAt(location: FieldLocation<*>): Reactive<String?> {
    val typed = location as FieldLocation<Any?>
    return limitedToIssueAt(typed.record, typed.path)
}

/** The serializer of the type [record] is, which declares this path's first field and so its annotations. */
@OptIn(InternalSerializationApi::class)
@Suppress("UNCHECKED_CAST")
private fun <T> Optic<T, *>.ownerSerializer(record: T): KSerializer<T>? =
    ((fields.firstOrNull() as? Field.Generated<*, *>)?.parent ?: (record as? VirtualInstance)?.type) as KSerializer<T>?

/**
 * The issue [AnnotationValidators.validateSkipSuspending] reported at [path], or at an element of the collection
 * [path] is.  Issues further inside belong to the fields there, which report them themselves.
 */
internal fun Map<String, String>.issueFor(path: AnyOptic<*>): String? {
    val key = path.fields.joinToString(".") { it.name }
    return this[key] ?: entries.firstOrNull { (at, _) -> at.startsWith("$key.") && at.removePrefix("$key.").all { it.isDigit() } }?.value
}

/**
 * Edits [field] of [on], reporting on its node, while the editor is shown, what [FormModule.validators] find wrong with
 * it and why its permissions' update restrictions would refuse it.
 */
internal fun <T> ElementWriter.CanAddTheme.editableField(form: FormModule, on: MutableValidated<T>, field: FormField<T>) {
    @Suppress("UNCHECKED_CAST")
    val value = on.lens(field.path as Optic<T, Any?>)
    val visibility = form.visibilityAt(field.location)
    val limitedToIssue = form.limitedToIssueAt(field.location)
    // The field's editor reports into a tree of its own, which reaches the record's as one issue under the field's
    // label: an editor's own issues ("The end is before the start.") don't know which field they are about.
    val editing = object : MutableReactive<Any?> by value {}.validated()
    // One audit for both: an audit's issue is seen above it, not by the audits and lenses made from it.
    val checked = editing.auditReactive(checkForSetOnIssue = false) {
        val record = on()
        val annotationIssue = field.path.ownerSerializer(record)?.let { form.annotationIssues(it, record).issueFor(field.path) }
        val problems = listOfNotNull(annotationIssue, limitedToIssue())
        if (problems.isEmpty()) null else Issue(problems.joinToString("\n"))
    }
    swapView {
        value.reportReactive {
            val issues = editing.issues()
            if (issues.isEmpty()) null
            else Issue(issues.joinToString("\n") { it.summary }, "${field.label}: ${issues.joinToString("; ") { it.summary }}")
        }
        ::shown { visibility() != FieldVisibility.HIDDEN }
        swapping(current = { visibility() }) {
            when (it) {
                FieldVisibility.EDIT -> fieldEditor(form, field, checked)
                FieldVisibility.READ -> fieldView(form, field, value)
                FieldVisibility.HIDDEN -> {}
            }
        }
    }
}

internal fun <T> ElementWriter.CanAddTheme.readOnlyField(form: FormModule, on: Reactive<T>, field: FormField<T>) {
    @Suppress("UNCHECKED_CAST")
    val value = on.lens(field.path as Optic<T, Any?>)
    val visibility = form.visibilityAt(field.location)
    swapView {
        ::shown { visibility() != FieldVisibility.HIDDEN }
        swapping(current = { visibility() != FieldVisibility.HIDDEN }) { shown ->
            if (shown) fieldView(form, field, value)
        }
    }
}

private fun ViewWriter.fieldEditor(form: FormModule, field: FormField<*>, value: MutableValidated<Any?>) {
    val sentence = field.leaf.sentence
    when {
        field.leaf.doesNotNeedLabel -> form.form(field.context, value)()
        sentence != null -> withSentence(sentence) { form.form(field.context, value)() }
        else -> form.labeledFormWithSwitcher(field.context, value, field.label, field.leaf.description)()
    }
}

private fun ViewWriter.fieldView(form: FormModule, field: FormField<*>, value: Reactive<Any?>) {
    val sentence = field.leaf.sentence
    when {
        field.leaf.doesNotNeedLabel -> form.view(field.context, value)()
        sentence != null -> withSentence(sentence) { form.view(field.context, value)() }
        else -> form.labeledViewWithSwitcher(field.context, value, field.label, field.leaf.description)()
    }
}

/** Lays out a `@Sentence` field as "Before _ after" with the control inline. */
private fun ViewWriter.withSentence(sentence: String, control: ViewWriter.() -> Unit) {
    row {
        sentence.substringBefore('_').takeIf { it.isNotBlank() }?.let { text(it) }
        control()
        sentence.substringAfter('_').removePrefix("_").takeIf { it.isNotBlank() }?.let { text(it) }
    }
}

/** Maximum combined width (in rem) of fields rendered side-by-side. */
private const val MAX_ROW_WIDTH = 50.0

/** Maximum number of fields rendered side-by-side. */
private const val MAX_ROW_FIELDS = 4

/** Width (in rem) assumed for a field whose renderer gives no width hint. */
private const val UNKNOWN_FIELD_WIDTH = 10.0

/** Extra rem of screen the page needs beyond the fields themselves before a row can stay horizontal. */
private const val ROW_SCREEN_MARGIN = 10.0

/** Stacks [fields] in a column, except that `@Group` members share a row when they fit. */
internal fun <T> ElementWriter.CanAddTheme.fieldRows(
    form: FormModule,
    fields: List<FormField<T>>,
    renderField: ElementWriter.CanAddTheme.(FormField<T>) -> Unit,
) {
    fun FormField<T>.width() = form.columnWidth(context) ?: UNKNOWN_FIELD_WIDTH

    val rows = mutableListOf<List<FormField<T>>>()
    val emittedGroups = mutableSetOf<String>()
    for (field in fields) {
        val groupName = field.leaf.group
        if (groupName == null) {
            rows.add(listOf(field))
            continue
        }
        if (!emittedGroups.add(groupName)) continue  // already emitted alongside the rest of its group
        val members = fields.filter { it.leaf.group == groupName }
        if (members.size <= MAX_ROW_FIELDS && members.sumOf { it.width() } <= MAX_ROW_WIDTH) rows.add(members)
        else members.forEach { rows.add(listOf(it)) }
    }

    col {
        for (row in rows) {
            if (row.size == 1) {
                renderField(row.single())
            } else {
                // Stack vertically once the screen can no longer hold the fields at their desired widths
                rowCollapsingToColumn((row.sumOf { it.width() } + ROW_SCREEN_MARGIN).rem) {
                    for (field in row) expanding.renderField(field)
                }
            }
        }
    }
}
