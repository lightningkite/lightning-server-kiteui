package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Align
import com.lightningkite.kiteui.models.ErrorSemantic
import com.lightningkite.kiteui.views.Element
import com.lightningkite.kiteui.views.ElementContext
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.kiteui.views.lazyContextAddon
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.validation.IssueTracking
import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.atStart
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
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.StructureKind

/** One labeled field: an editor when editable, a view when read-only, nothing when hidden. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.field(
    on: MutableValidated<T>,
    path: Optic<T, *>,
    label: String = path.fields.last().displayName,
) {
    editableField(form, on, FormField(path, label, FieldLocation(on, path), path.ownerSerialName(), emptyList()))
}

/** The same field, read-only. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.field(
    on: Reactive<T>,
    path: Optic<T, *>,
    label: String = path.fields.last().displayName,
) {
    readOnlyField(form, on, FormField(path, label, FieldLocation(on, path), path.ownerSerialName(), emptyList()))
}

/**
 * Several fields stacked, with @Group members sharing a row when they fit (today's layout).  When the record's
 * permissions couldn't be loaded, a line above them says so.
 */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.fields(on: MutableValidated<T>, paths: List<Optic<T, *>>) {
    val fields = form.markingRequired(paths.map { FormField(it, it.fields.last().displayName, FieldLocation(on, it), it.ownerSerialName(), emptyList()) })
    col {
        permissionsFailedNotice(form, on, paths)
        fieldRows(form, fields, sizeToContent = true) { editableField(form, on, it) }
    }
}

/** The same fields, read-only; a renderer drawing them passes its context's [enclosing], so they are drawn inside it. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.fields(on: Reactive<T>, paths: List<Optic<T, *>>, enclosing: List<Enclosure> = emptyList()) {
    val fields = paths.map { FormField(it, it.fields.last().displayName, FieldLocation(on, it), it.ownerSerialName(), enclosing) }
    col {
        permissionsFailedNotice(form, on, paths)
        fieldRows(form, fields, sizeToContent = false) { readOnlyField(form, on, it) }
    }
}

private fun <T> ViewWriter.permissionsFailedNotice(form: FormModule, on: Reactive<T>, paths: List<Optic<T, *>>) {
    val path = paths.firstOrNull() ?: return
    val failed = form.permissionsFailed(on, path)
    shownWhen { failed() }.subtext("Your permissions couldn't be loaded, so this is read-only, and a field hidden from you may show a placeholder.")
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
    private val ownerSerialName: String?,
    private val enclosing: List<Enclosure>,
    /** Said after the label on the form only, such as " *" for a required field; issues name the field by [label]. */
    val mark: String = "",
) {
    fun marked(mark: String): FormField<T> = FormField(path, label, location, ownerSerialName, enclosing, mark)

    val leaf: Field<*, *> = path.fields.last()
    val context: RenderContext<Any?> = RenderContext(
        path.readSerializer,
        if (ownerSerialName == null) leaf.serializableAnnotations else leaf.serializableAnnotationsWithPkAnnotationIfId(ownerSerialName),
        location,
        Place.Block,
        enclosing,
    )

    /**
     * How wide this field wants to be, or null when it needs the whole width: text of no known length, or a renderer
     * that draws its own label (a section such as a record or a list, whose width is only for a table column; a checkbox).
     */
    fun width(form: FormModule): Dimension? = form.width(context)?.takeUnless { form.editRenderer(context).drawsLabel }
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
 * Whether a field must be filled in: it can't be null, its type gives it no default, and it isn't a yes-or-no (unticked
 * is an answer) or a collection (empty is one).
 */
@OptIn(ExperimentalSerializationApi::class, InternalSerializationApi::class)
internal fun Field<*, *>.isRequired(): Boolean {
    val descriptor = serializer.descriptor
    val hasDefault = when (this) {
        is Field.Generated<*, *> -> parent.descriptor.isElementOptional(index)
        // A server's schema marks only a computed default (Clock.System.now()) optional; a fixed one is in defaultJson.
        is Field.FromVirtualField -> source.optional || source.defaultJson != null
        else -> false
    }
    return !descriptor.isNullable && !hasDefault && descriptor.kind != PrimitiveKind.BOOLEAN &&
        descriptor.kind != StructureKind.LIST && descriptor.kind != StructureKind.MAP
}

/**
 * [fields] with the minority of those the annotations leave editable marked in their labels: when most are required,
 * "(optional)" after each optional one, otherwise " *" after each required one.
 */
internal fun <T> FormModule.markingRequired(fields: List<FormField<T>>): List<FormField<T>> {
    val editable = fields.filter { rulesVisibility(it.location) == FieldVisibility.EDIT }
    val required = editable.filter { it.leaf.isRequired() }
    if (required.isEmpty()) return fields
    val markOptional = required.size * 2 > editable.size
    return fields.map { field ->
        when {
            field !in editable -> field
            markOptional && field !in required -> field.marked(" (optional)")
            !markOptional && field in required -> field.marked(" *")
            else -> field
        }
    }
}

/**
 * This issue's problems, a line each, named under [label]: "Phone: …" for the field's own, "Emergency Contact, Phone: …"
 * for one a field inside it already named.  An issue a field reports names where it is in its description, so a
 * description that is only its summary is one nobody has named yet.
 */
internal fun Issue.namedUnder(label: String): String =
    if (description == summary) summary.lines().joinToString("\n") { "$label: $it" }
    else description.lines().joinToString("\n") { "$label, $it" }

// Each field's current issue and the field drawn for it, for a line of notSavedSummary to bring into view.
internal val ElementContext.issueTargets: MutableMap<Issue, Element> by lazyContextAddon { mutableMapOf() }

/**
 * For the top of a record's form: once a save was attempted (KiteUI's `submitAttempted`) and [record] has issues,
 * "Not saved." with how many problems and a line for each, naming its field as the form labels it; clicking a line
 * brings that field into view.  Write it before the form, in the same container, so the form's fields are found.
 */
public fun ViewWriter.notSavedSummary(record: IssueTracking): RowOrCol {
    // Read first, so it is kept on the container the fields are then written in.
    val targets = context.issueTargets
    val submitAttempted = context.submitAttempted
    val lines = remember { record.issues().flatMap { issue -> issue.description.lines().map { issue to it } } }
    return shownWhen { submitAttempted() && lines().isNotEmpty() }.themed(ErrorSemantic).col {
        text { ::content { lines().size.let { if (it == 1) "Not saved. 1 problem:" else "Not saved. $it problems:" } } }
        colOfExpensive(lines) { (issue, line) ->
            button {
                text(line)
                onClick { targets[issue]?.scrollIntoView(horizontal = null, vertical = Align.Center) }
            }
        }
    }
}

/**
 * Edits [field] of [on], reporting on its node, while the editor is shown, what [FormModule.validators] find wrong with
 * it and why its permissions' update restrictions would refuse it.
 */
internal fun <T> ElementWriter.CanAddTheme.editableField(form: FormModule, on: MutableValidated<T>, field: FormField<T>) {
    @Suppress("UNCHECKED_CAST")
    val value = on.lens(field.path as Optic<T, Any?>)
    val visibility = form.visibility(field.location)
    val limitedToIssue = form.limitedToIssueAt(field.location)
    // The field's editor reports into a tree of its own, which reaches the record's as one issue under the field's
    // label: an editor's own issues ("The range ends on …, before it starts on …") don't know which field they are about.
    val editing = object : MutableReactive<Any?> by value {}.validated()
    // One audit for both: an audit's issue is seen above it, not by the audits and lenses made from it.
    val checked = editing.auditReactive(checkForSetOnIssue = false) {
        val record = on()
        val annotationIssue = field.path.ownerSerializer(record)?.let { form.annotationIssues(it, record).issueFor(field.path) }
        val problems = listOfNotNull(annotationIssue, limitedToIssue())
        if (problems.isEmpty()) null else Issue(problems.joinToString("\n"))
    }
    val targets = context.issueTargets
    swapView {
        val element = this
        var reported: Issue? = null
        value.reportReactive {
            val issues = editing.issues()
            reported?.let { targets.remove(it) }
            reported = if (issues.isEmpty()) null
            else Issue(issues.joinToString("\n") { it.summary }, issues.joinToString("\n") { it.namedUnder(field.label) })
            reported?.also { targets[it] = element }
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
    val visibility = form.visibility(field.location)
    swapView {
        ::shown { visibility() != FieldVisibility.HIDDEN }
        swapping(current = { visibility() != FieldVisibility.HIDDEN }) { shown ->
            if (shown) fieldView(form, field, value)
        }
    }
}

private fun ViewWriter.fieldEditor(form: FormModule, field: FormField<*>, value: MutableValidated<Any?>) {
    val sentence = field.leaf.sentence
    val description = field.leaf.description
    withRendererMenu(form, field.context, form.editOptions(field.context)) {
        when {
            field.leaf.doesNotNeedLabel -> form.form(field.context, value)()
            sentence != null -> withSentence(sentence) { form.form(field.context, value)() }
            form.editRenderer(field.context).drawsLabel -> form.form(field.context.copy(label = field.label + field.mark, description = description), value)()
            else -> fieldWithoutBorder(field.label + field.mark, description, validate = value) { form.form(field.context, value)() }
        }
    }
}

private fun ViewWriter.fieldView(form: FormModule, field: FormField<*>, value: Reactive<Any?>) {
    val sentence = field.leaf.sentence
    val description = field.leaf.description
    val shown = field.context.notNull()
    withRendererMenu(form, shown, form.options(shown)) {
        when {
            field.leaf.doesNotNeedLabel -> form.view(field.context, value)()
            sentence != null -> withSentence(sentence) { form.view(field.context, value)() }
            // The view draws an absent value as absent, but without the label its renderer would have drawn.
            else -> swapView {
                val viewer = form.viewRenderer(shown)
                swapping(current = { viewer.drawsLabel && !isAbsent(value()) }) { drawsItsLabel ->
                    if (drawsItsLabel) form.view(field.context.copy(label = field.label, description = description), value)()
                    else fieldWithoutBorder(field.label, description) { form.view(field.context, value)() }
                }
            }
        }
    }
}

private fun ViewWriter.withSentence(sentence: String, control: ViewWriter.() -> Unit) {
    row {
        sentence.substringBefore('_').takeIf { it.isNotBlank() }?.let { text(it) }
        control()
        sentence.substringAfter('_').removePrefix("_").takeIf { it.isNotBlank() }?.let { text(it) }
    }
}

private const val MAX_ROW_WIDTH_REM = 50.0
private const val MAX_ROW_FIELDS = 4
private const val UNKNOWN_FIELD_WIDTH_REM = 12.0
// Room the page needs beside the fields themselves before a row can stay horizontal.
private const val ROW_SCREEN_MARGIN_REM = 10.0

private fun FormField<*>.widthRem(form: FormModule) = width(form)?.let { it.px / 1.rem.px } ?: UNKNOWN_FIELD_WIDTH_REM

/**
 * The first word of a camel-case name that has more than one (`mailing` of `mailingCity`), which fields side by side
 * share when they are probably about one thing.  `is` and `has` only say a yes-or-no follows, so they say nothing.
 */
private fun FormField<*>.prefixWord(): String? {
    val name = leaf.name
    val word = name.takeWhile { !it.isUpperCase() }
    return word.takeIf { it.isNotEmpty() && it.length < name.length && it != "is" && it != "has" }
}

/** A group's members share a line only when there are few enough of them and they fit at their widths. */
private fun <T> splitUnlessItFits(form: FormModule, members: List<FormField<T>>): List<List<FormField<T>>> =
    if (members.size <= MAX_ROW_FIELDS && members.sumOf { it.widthRem(form) } <= MAX_ROW_WIDTH_REM) listOf(members)
    else members.map { listOf(it) }

/**
 * Each field on a line of its own, except that a group shares one when it fits: the members of a `@Group` wherever they
 * are, and fields side by side whose names start with the same [prefixWord] (an explicit `@Group` wins).
 */
internal fun <T> groupedRows(form: FormModule, fields: List<FormField<T>>): List<List<FormField<T>>> {
    val groups = mutableListOf<MutableList<FormField<T>>>()
    val emittedGroups = mutableSetOf<String>()
    var previousPrefix: String? = null
    for (field in fields) {
        val groupName = field.leaf.group
        if (groupName != null) {
            previousPrefix = null
            if (emittedGroups.add(groupName)) groups.add(fields.filter { it.leaf.group == groupName }.toMutableList())
            continue
        }
        val prefix = field.prefixWord()
        if (prefix != null && prefix == previousPrefix) groups.last().add(field)
        else groups.add(mutableListOf(field))
        previousPrefix = prefix
    }
    return groups.flatMap { splitUnlessItFits(form, it) }
}

/**
 * Fields grouped on one line, stacked once the screen can no longer hold them at their desired widths.  With
 * [sizeToContent] each is as wide as its [FormField.width] and one without takes the rest; otherwise they share the line.
 */
private fun <T> ElementWriter.CanAddTheme.groupRow(
    form: FormModule,
    row: List<FormField<T>>,
    sizeToContent: Boolean,
    renderField: ElementWriter.CanAddTheme.(FormField<T>) -> Unit,
) {
    rowCollapsingToColumn((row.sumOf { it.widthRem(form) } + ROW_SCREEN_MARGIN_REM).rem) {
        for (field in row) {
            val width = field.width(form)
            if (sizeToContent && width != null) sizeConstraints(width = width).renderField(field)
            else expanding.renderField(field)
        }
    }
}

/** [sizeToContent]: each field is only as wide as [FormField.width] says, at the line's start. */
internal fun <T> ElementWriter.CanAddTheme.fieldRows(
    form: FormModule,
    fields: List<FormField<T>>,
    sizeToContent: Boolean,
    renderField: ElementWriter.CanAddTheme.(FormField<T>) -> Unit,
) {
    col {
        for (row in groupedRows(form, fields)) {
            if (row.size == 1) {
                val field = row.single()
                val width = field.width(form)
                if (sizeToContent && width != null) atStart.sizeConstraints(width = width).renderField(field)
                else renderField(field)
            } else {
                groupRow(form, row, sizeToContent, renderField)
            }
        }
    }
}

/**
 * The fields of a record inside a record, which belong together by being in it: in order, those with a [FormField.width]
 * flow together, and one that needs the whole width takes a line of its own, the flow resuming after it.  Fields that
 * need the whole width share a line as [groupedRows] puts fields side by side with the same [prefixWord].
 */
internal fun <T> flowingRows(form: FormModule, fields: List<FormField<T>>): List<List<FormField<T>>> {
    val rows = mutableListOf<MutableList<FormField<T>>>()
    var flowing = false
    var previousPrefix: String? = null
    for (field in fields) {
        val flows = field.width(form) != null
        val prefix = if (flows) null else field.prefixWord()
        when {
            flows && flowing -> rows.last().add(field)
            prefix != null && prefix == previousPrefix -> rows.last().add(field)
            else -> rows.add(mutableListOf(field))
        }
        flowing = flows
        previousPrefix = prefix
    }
    return rows.flatMap { row -> if (row.first().width(form) == null) splitUnlessItFits(form, row) else listOf(row) }
}

/** [flowingRows] at their widths, each flow wrapping onto further lines once its fields no longer fit. */
internal fun <T> ElementWriter.CanAddTheme.fieldFlow(
    form: FormModule,
    fields: List<FormField<T>>,
    renderField: ElementWriter.CanAddTheme.(FormField<T>) -> Unit,
) {
    col {
        for (row in flowingRows(form, fields)) {
            val first = row.first()
            if (first.width(form) == null) {
                if (row.size == 1) renderField(first) else groupRow(form, row, sizeToContent = true, renderField)
            } else rowWrapping {
                for (field in row) sizeConstraints(width = field.width(form)).renderField(field)
            }
        }
    }
}
