@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.lensing.validation.IssueTracking
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.lightningserver.admin.walkDataClassPathsLimitedRecursion
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactiveSuspending
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.lensing.lensByElementAssumingSetNeverManipulates
import com.lightningkite.services.data.IsRawString
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ConditionSerializer
import com.lightningkite.services.database.default
import com.lightningkite.services.database.listElement
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.IdentityLens
import com.lightningkite.services.database.optics.NotNullOptic
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.optics.raw
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlin.time.Instant

/** One row per filter: field, operator chosen by the field's type, value. Registered by registerCondition(). */
public object SimpleConditionRenderer : LegacyRenderer<Condition<Any?>> {
    override val name: String = "Simple"

    override fun priority(context: RenderContext<Condition<Any?>>, module: FormModule): Float {
        val type = (context.serializer as? ConditionSerializer<*>)?.inner ?: return -1f
        return if (type.fields != null && !type.descriptor.isInline) 2f else -1f
    }

    override fun columnWidth(context: RenderContext<Condition<Any?>>, module: FormModule): Double = 20.0

    @Suppress("UNCHECKED_CAST")
    override fun form(
        context: RenderContext<Condition<Any?>>,
        value: MutableReactive<Condition<Any?>>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit {
        val type = (context.serializer as ConditionSerializer<Any?>).inner
        val parts = value.lens(get = { it.parts() }, set = { it.joined() })
        return {
            col {
                colOf(parts.lensByElementAssumingSetNeverManipulates()) { element ->
                    val part = element.flatten()
                    val shape = remember { part().toFilterRow(type)?.let { it.path to it.operator } }
                    swapping(current = { shape() }) { shape ->
                        row {
                            if (shape == null) {
                                centered.expanding.text { ::content { part().friendly() } }
                            } else {
                                val (path, operator) = shape
                                centered.text(path.label)
                                centered.fieldTheme.select {
                                    bind(
                                        part.lens(
                                            get = { operator },
                                            modify = { old, newOperator ->
                                                val oldValue = old.toFilterRow(type)?.value
                                                val keepsValue = path.valueSerializer(operator)?.descriptor == path.valueSerializer(newOperator)?.descriptor
                                                FilterRow(path, newOperator, if (keepsValue) oldValue else path.defaultValue(newOperator)).toCondition()
                                            }
                                        ),
                                        Constant(path.serializer.filterOperators())
                                    ) { it.label }
                                }
                                val valueType = path.valueSerializer(operator) as KSerializer<Any?>?
                                if (valueType == null) expanding.space()
                                else expanding.frame {
                                    module.form(
                                        RenderContext(valueType, path.fields.last().serializableAnnotations),
                                        part.lens(
                                            get = { it.toFilterRow(type)?.value ?: path.defaultValue(operator) },
                                            set = { FilterRow(path, operator, it).toCondition() }
                                        )
                                    )()
                                }
                            }
                            centered.button {
                                icon(Icon.close.copy(width = 1.rem, height = 1.rem), "Remove filter")
                                onClick { parts set (parts() - part()) }
                            }
                        }
                    }
                }

                val picking = Signal(false)
                button {
                    row {
                        centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add")
                        centered.text("Add filter")
                    }
                    onClick { picking.value = !picking.value }
                }
                shownWhen { picking() }.col {
                    val search = Signal("")
                    fieldTheme.textInput {
                        hint = "Search fields"
                        content bind search
                    }
                    sizeConstraints(maxHeight = 20.rem).scrolling.col {
                        colOfExpensive(remember { module.isMeFilters(type) }) { (label, mine) ->
                            shownWhen { label.contains(search(), ignoreCase = true) }.button {
                                text(label)
                                onClick {
                                    picking.value = false
                                    parts set (parts() + mine)
                                }
                            }
                        }
                        for (path in filterablePaths(type)) {
                            val label = path.label
                            shownWhen { label.contains(search(), ignoreCase = true) }.button {
                                text(label)
                                onClick {
                                    picking.value = false
                                    val operator = path.serializer.filterOperators().first()
                                    val startingValue = try {
                                        path.defaultValue(operator)
                                    } catch (e: Exception) {
                                        println("WARN: Can't filter on ${type.descriptor.serialName}.${path.fields.joinToString(".") { it.name }}: no default ${operator.label} value to start from. $e")
                                        return@onClick
                                    }
                                    parts set (parts() + FilterRow(path, operator, startingValue).toCondition())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun view(
        context: RenderContext<Condition<Any?>>,
        value: Reactive<Condition<Any?>>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value().friendly() } }
    }

    override fun labeledForm(
        context: RenderContext<Condition<Any?>>,
        value: MutableReactive<Condition<Any?>>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldWithoutBorder(label, description, validate = value as? IssueTracking) { form(context, value, module)() }
    }

    override fun labeledView(
        context: RenderContext<Condition<Any?>>,
        value: Reactive<Condition<Any?>>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldWithoutBorder(label, description) { view(context, value, module)() }
    }
}

/** Each part of an And as a removable chip, worded by [chipText], wrapping onto more lines as needed. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.conditionChips(condition: MutableReactive<Condition<T>>) {
    val parts = condition.lens(get = { it.parts() }, set = { it.joined() })
    // Hidden while empty, so it leaves no gap in the row it sits in.
    val chipRow: ElementWriter.(RowWrapping.() -> Unit) -> RowWrapping = { setup ->
        rowWrapping {
            ::shown { parts().isNotEmpty() }
            setup()
        }
    }
    renderListIn(chipRow, parts) { part ->
        card.row {
            gap = 0.25.rem
            // The plain wording first, so a reference shows its ID until its title has loaded.
            val wording = Signal("")
            reactiveSuspending {
                val shown = part()
                wording.value = shown.friendly()
                wording.value = form.chipText(shown)
            }
            centered.text { ::content { wording() } }
            centered.button {
                icon(Icon.close.copy(width = 0.75.rem, height = 0.75.rem), "Remove filter")
                onClick { parts set (parts() - part()) }
            }
        }
    }
}

/** A condition read as the flat And the editors show: `Always` has no parts, any other non-And is one. */
public fun <T> Condition<T>.parts(): List<Condition<T>> = when (this) {
    Condition.Always -> emptyList()
    is Condition.And -> conditions
    else -> listOf(this)
}

/** The condition whose [parts] these are. */
public fun <T> List<Condition<T>>.joined(): Condition<T> = if (isEmpty()) Condition.Always else Condition.And(this)

/** The signed-in user: the serial name of their model, and their ID. */
public data class SignedIn(val typeName: String, val id: Any)

/**
 * "<Field> is me" for each field of [type] that references the signed-in user, with the condition the simple filter
 * writes for that field and the user's ID, so it reads back as an ordinary row.  None until [FormModule.signedIn] is known.
 */
@Suppress("UNCHECKED_CAST")
context(reactive: ReactiveContext)
public fun <T> FormModule.isMeFilters(type: KSerializer<T>): List<Pair<String, Condition<T>>> {
    val me = with(reactive) { signedIn() } ?: return emptyList()
    return filterablePaths(type as KSerializer<Any?>)
        .filter { FilterOperator.Is in it.serializer.filterOperators() && it.referencedTypeName() == me.typeName }
        .map { "${it.label} is me" to FilterRow(it, FilterOperator.Is, me.id).toCondition() as Condition<T> }
}

private fun Optic<Any?, Any?>.referencedTypeName(): String? =
    ForeignKeyRenderer.referencedTypeName(RenderContext(nonNullType, fields.last().serializableAnnotations))

/**
 * How a chip words [part]: as [friendly], except that the value a field is compared with reads as the field's renderer
 * exports it (a reference as its record's title), and the signed-in user as "me".
 */
@Suppress("UNCHECKED_CAST")
internal suspend fun FormModule.chipText(part: Condition<*>): String {
    val path = mutableListOf<Field<*, *>>()
    var rest: Condition<*> = part
    while (true) {
        val current = rest
        rest = when (current) {
            is Condition.OnField<*, *> -> {
                path += current.key
                current.condition
            }
            is Condition.IfNotNull<*> -> current.condition
            else -> break
        }
    }
    val field = path.lastOrNull() ?: return part.friendly()
    val valueType = (field.serializer.nullElement() ?: field.serializer) as KSerializer<Any?>
    val context = RenderContext(valueType, field.serializableAnnotations)
    val me = signedIn()?.takeIf { it.typeName == ForeignKeyRenderer.referencedTypeName(context) }
    suspend fun texts(values: Collection<Any?>): String =
        values.zip(select(context).exportTexts(context, values.toList(), this)) { value, text -> if (me != null && value == me.id) "me" else text }
            .joinToString(" or ")
    val name = path.joinToString(" ") { it.displayName.lowercase() }
    return when (rest) {
        is Condition.Equal<*> -> rest.value?.let { "$name is ${texts(listOf(it))}" } ?: "$name is not set"
        is Condition.NotEqual<*> -> rest.value?.let { "$name isn't ${texts(listOf(it))}" } ?: "$name is set"
        is Condition.Inside<*> -> "$name is " + texts(rest.values)
        is Condition.NotInside<*> -> "$name isn't " + texts(rest.values)
        else -> part.friendly()
    }
}

internal enum class FilterOperator(val label: String) {
    TextContains("contains"),
    Is("is"),
    IsOneOf("is one of"),
    AtLeast("at least"),
    AtMost("at most"),
    IsSet("is set"),
    IsNotSet("is not set"),
    HasItem("contains"),
}

/** One filter row: a field of the record ([path] ends at it), an operator, and the operator's value (null for "is set"/"is not set"). */
internal data class FilterRow(val path: Optic<Any?, Any?>, val operator: FilterOperator, val value: Any?)

private val timeTypes = setOf(
    Instant.serializer().descriptor.serialName,
    LocalDate.serializer().descriptor.serialName,
    LocalDateTime.serializer().descriptor.serialName,
    LocalTime.serializer().descriptor.serialName,
)

internal val numberKinds = setOf(PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG, PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE)

private fun KSerializer<*>.isTextType() =
    descriptor.serialName == "kotlin.String" || descriptor.serialName in IsRawString.serialNames

/** The operators for a field of this type, in the order offered; empty when the editor has none for it. */
internal fun KSerializer<*>.filterOperators(): List<FilterOperator> {
    val inner = nullElement() ?: return valueOperators()
    return inner.valueOperators() + FilterOperator.IsSet + FilterOperator.IsNotSet
}

private fun KSerializer<*>.valueOperators(): List<FilterOperator> {
    val element = listElement()
    return when {
        isTextType() -> listOf(FilterOperator.TextContains, FilterOperator.Is)
        element != null ->
            if (!element.descriptor.isNullable && element.valueOperators().isNotEmpty()) listOf(FilterOperator.HasItem)
            else emptyList()
        descriptor.kind in numberKinds || descriptor.serialName in timeTypes -> listOf(FilterOperator.AtLeast, FilterOperator.AtMost, FilterOperator.Is)
        descriptor.kind is PrimitiveKind || descriptor.kind == SerialKind.ENUM || descriptor.isInline -> listOf(FilterOperator.Is, FilterOperator.IsOneOf)
        else -> emptyList()
    }
}

@Suppress("UNCHECKED_CAST")
private val Optic<Any?, Any?>.nonNullType: KSerializer<Any?>
    get() = (serializer.nullElement() ?: serializer) as KSerializer<Any?>

/** The serializer of the value [operator] compares this field with, or null when it takes none. */
internal fun Optic<Any?, Any?>.valueSerializer(operator: FilterOperator): KSerializer<*>? = when (operator) {
    FilterOperator.TextContains -> String.serializer()
    FilterOperator.Is, FilterOperator.AtLeast, FilterOperator.AtMost -> nonNullType
    FilterOperator.IsOneOf -> SetSerializer(nonNullType)
    FilterOperator.HasItem -> nonNullType.listElement()
    FilterOperator.IsSet, FilterOperator.IsNotSet -> null
}

internal fun Optic<Any?, Any?>.defaultValue(operator: FilterOperator): Any? = when (operator) {
    FilterOperator.IsOneOf -> emptySet<Any?>()
    else -> valueSerializer(operator)?.default()
}

private val Optic<*, *>.label: String get() = fields.joinToString(" - ") { it.displayName }

/** Every field of [type] the editor has operators for, nested ones included, indexed fields first. */
@Suppress("UNCHECKED_CAST")
internal fun filterablePaths(type: KSerializer<Any?>): List<Optic<Any?, Any?>> =
    type.fields!!.walkDataClassPathsLimitedRecursion(type)
        // The walk steps into a nullable field without notNull, which reads fine but maps conditions wrongly.
        .map { walked -> walked.fields.fold(IdentityLens(type) as Optic<Any?, Any?>) { path, field -> path.then(field) } }
        // A value class is edited whole; its wrapped field is not a filter of its own.
        .filter { path -> path.fields.dropLast(1).none { it.serializer.descriptor.isInline } }
        .filter { it.serializer.filterOperators().isNotEmpty() }
        .sortedBy { !it.fields.last().indexed }
        .toList()

/** [field] of what this path reaches, stepping past null with notNull so conditions map through it. */
@Suppress("UNCHECKED_CAST")
private fun Optic<Any?, Any?>.then(field: Field<*, *>): Optic<Any?, Any?> =
    (if (serializer.descriptor.isNullable) NotNullOptic(this) as Optic<Any?, Any?> else this) + (field as Field<Any?, Any?>)

@Suppress("UNCHECKED_CAST")
internal fun FilterRow.toCondition(): Condition<Any?> {
    val valuePath: Optic<Any?, Any?> =
        if (path.serializer.descriptor.isNullable) NotNullOptic(path) as Optic<Any?, Any?> else path
    return when (operator) {
        FilterOperator.TextContains ->
            if (valuePath.serializer.descriptor.serialName == "kotlin.String") valuePath.mapCondition(Condition.StringContains(value as String, ignoreCase = true) as Condition<Any?>)
            else (valuePath as Optic<Any?, IsRawString>).raw.mapCondition(Condition.StringContains(value as String, ignoreCase = true))
        FilterOperator.Is -> valuePath.mapCondition(Condition.Equal(value))
        FilterOperator.IsOneOf -> valuePath.mapCondition(Condition.Inside(value as Set<Any?>))
        FilterOperator.AtLeast -> valuePath.mapCondition(atLeast<String>(value))
        FilterOperator.AtMost -> valuePath.mapCondition(atMost<String>(value))
        FilterOperator.HasItem -> valuePath.mapCondition(Condition.CollectionAnyElements<Collection<Any?>, Any?>(Condition.Equal(value)) as Condition<Any?>)
        FilterOperator.IsSet -> path.mapCondition(Condition.NotEqual(null))
        FilterOperator.IsNotSet -> path.mapCondition(Condition.Equal(null))
    }
}

// The comparison conditions need a T : Comparable<T> that a runtime-typed value can't name.  The cast inside a generic
// function is erased, so the type argument callers pass is only a stand-in.
@Suppress("UNCHECKED_CAST")
private fun <C : Comparable<C>> atLeast(value: Any?): Condition<Any?> = Condition.GreaterThanOrEqual(value as C) as Condition<Any?>

@Suppress("UNCHECKED_CAST")
private fun <C : Comparable<C>> atMost(value: Any?): Condition<Any?> = Condition.LessThanOrEqual(value as C) as Condition<Any?>

/** Reads back a condition [FilterRow.toCondition] produced on [type]; null for any other shape. */
@Suppress("UNCHECKED_CAST")
internal fun Condition<Any?>.toFilterRow(type: KSerializer<Any?>): FilterRow? {
    // The path so far, and the condition on what it reaches.
    var path: Optic<Any?, Any?> = IdentityLens(type)
    var rest: Condition<Any?> = this
    while (true) {
        val pathType = path.serializer
        if (path.fields.isNotEmpty()) rowAt(path, rest)?.let { return it }
        val inner = pathType.nullElement() as KSerializer<Any?>?
        val onField = when {
            inner == null -> rest as? Condition.OnField<Any?, Any?>
            else -> (rest as? Condition.IfNotNull<Any?>)?.condition as? Condition.OnField<Any?, Any?>
        } ?: return null
        val record = inner ?: pathType
        if (record.descriptor.isInline || record.fields?.contains(onField.key) != true) return null
        path = path.then(onField.key)
        rest = onField.condition
    }
}

/** The row for [condition] applied directly to the field [path] ends at, if it is one the editor produces. */
@Suppress("UNCHECKED_CAST")
private fun rowAt(path: Optic<Any?, Any?>, condition: Condition<Any?>): FilterRow? {
    val operators = path.serializer.filterOperators()
    fun row(operator: FilterOperator, value: Any?) = if (operator in operators) FilterRow(path, operator, value) else null
    if (path.serializer.descriptor.isNullable) {
        return when {
            condition is Condition.Equal<*> && condition.value == null -> row(FilterOperator.IsNotSet, null)
            condition is Condition.NotEqual<*> && condition.value == null -> row(FilterOperator.IsSet, null)
            condition is Condition.IfNotNull<*> -> valueRowAt(path, condition.condition as Condition<Any?>, ::row)
            else -> null
        }
    }
    return valueRowAt(path, condition, ::row)
}

private fun valueRowAt(
    path: Optic<Any?, Any?>,
    condition: Condition<Any?>,
    row: (FilterOperator, Any?) -> FilterRow?,
): FilterRow? {
    val type = path.nonNullType
    return when (condition) {
        is Condition.StringContains ->
            if (condition.ignoreCase && type.descriptor.serialName == "kotlin.String") row(FilterOperator.TextContains, condition.value) else null
        is Condition.OnField<*, *> -> {
            val contains = condition.condition as? Condition.StringContains
            if (type.descriptor.serialName in IsRawString.serialNames && contains != null && contains.ignoreCase &&
                type.fields?.singleOrNull() == condition.key
            ) row(FilterOperator.TextContains, contains.value) else null
        }
        is Condition.Equal<*> -> row(FilterOperator.Is, condition.value)
        is Condition.Inside<*> -> row(FilterOperator.IsOneOf, condition.values)
        is Condition.GreaterThanOrEqual<*> -> row(FilterOperator.AtLeast, condition.value)
        is Condition.LessThanOrEqual<*> -> row(FilterOperator.AtMost, condition.value)
        is Condition.CollectionAnyElements<*, *> -> (condition.condition as? Condition.Equal<*>)?.let { row(FilterOperator.HasItem, it.value) }
        else -> null
    }
}
