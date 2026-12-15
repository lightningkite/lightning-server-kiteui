package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.l2.errorText
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.l2.LabelGapSemantic
import com.lightningkite.kiteui.views.l2.LabelSemantic
import com.lightningkite.kiteui.views.themed
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.kiteui.reactive.issueText
import com.lightningkite.kiteui.reactive.validate
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.lensing.validation.IssueTracking
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.simplify
import kotlinx.serialization.descriptors.SerialKind
import com.lightningkite.services.database.SerializableAnnotation
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

/**
 * A label over [content], drawn without an input's border, and once the form is submitted, [validate]'s issues under it
 * and the invalid outline on [content]'s first element, which draws its own border.
 */
@OptIn(ExperimentalContracts::class)
internal inline fun ElementWriter.fieldWithoutBorder(label: String, description: String? = null, validate: IssueTracking? = null, content: ElementWriter.CanAddTheme.() -> Unit) {
    contract { callsInPlace(content, InvocationKind.EXACTLY_ONCE) }
    val submitAttempted = context.submitAttempted
    col {
        themeChoice += LabelGapSemantic
        row {
            gap = 0.25.rem
            centered.themed(LabelSemantic).text(label)
            if (description != null) {
                centered.textPopover(description).icon(Icon.info.resize(1.rem), "Info")
            }
        }
        if (validate == null) content()
        else this.validate(validate, appliedWhen = { submitAttempted() }).content()
        if (validate != null) issueText(validate.issues, shownWhen = { submitAttempted() })
        errorText()
    }
}

/** The heading a section-like renderer, one that [Renderer.drawsLabel], draws over itself: [RenderContext.label], if any. */
internal fun ElementWriter.sectionHeading(context: RenderContext<*>) {
    val label = context.label ?: return
    row {
        h4(label)
        context.description?.let { centered.textPopover(it).icon(Icon.info.resize(1.rem), "Info") }
    }
}

/**
 * Render an editable form for a value.
 */
public inline fun <reified T> ElementWriter.CanAddTheme.form(module: FormModule, value: MutableReactive<T>): Unit = form(module, serializer(), value)

/**
 * Render a read-only view of a value.
 */
public inline fun <reified T> ElementWriter.CanAddTheme.view(module: FormModule, value: Reactive<T>): Unit = view(module, serializer(), value)

/**
 * Render an editable form for a value.
 */
public fun <T> ElementWriter.CanAddTheme.form(module: FormModule, serializer: KSerializer<T>, value: MutableReactive<T>) {
    val context = RenderContext(serializer)
    module.form(context, value.validated())(this)
}

/**
 * Render a read-only view of a value.
 */
public fun <T> ElementWriter.CanAddTheme.view(module: FormModule, serializer: KSerializer<T>, value: Reactive<T>) {
    val context = RenderContext(serializer)
    module.view(context, value)(this)
}

/**
 * [simplify], also knowing that a field holds one of its enum's values: a test that every value passes ("role is NoOne
 * or User or Admin or Developer or Root") is [Condition.Always].  For a condition shown to a person.
 */
public fun <T> Condition<T>.simplifyForReading(): Condition<T> = simplify().withEnumsCovered().simplify()

@Suppress("UNCHECKED_CAST")
private fun <T> Condition<T>.withEnumsCovered(): Condition<T> = when (this) {
    is Condition.And -> Condition.And(conditions.map { it.withEnumsCovered() })
    is Condition.Or -> Condition.Or(conditions.map { it.withEnumsCovered() })
    is Condition.OnField<*, *> -> {
        val type = key.serializer.descriptor
        val inside = condition as? Condition.Inside<*>
        if (inside != null && type.kind == SerialKind.ENUM && !type.isNullable && inside.values.toSet().size == type.elementsCount) Condition.Always
        else Condition.OnField(key as Field<T, Any?>, (condition as Condition<Any?>).withEnumsCovered())
    }
    else -> this
}

/**
 * Converts a Condition into a human-readable string for display.
 * Used in the UI to show users what filters are currently applied.
 */
public fun Condition<*>.toHumanReadableString(): String {
    return when (this) {
        Condition.Always -> "All"
        is Condition.And<*> -> conditions.joinToString(" and ") { it.toHumanReadableString() }
        is Condition.Or<*> -> conditions.joinToString(" or ") { it.toHumanReadableString() }
        Condition.Never -> "None"
        is Condition.OnField<*, *> -> this.key.displayName.lowercase() + " " + condition.toHumanReadableString()
        is Condition.Equal<*> -> if (value == null) "is not set" else "is $value"
        is Condition.NotEqual<*> -> if (value == null) "is set" else "isn't $value"
        is Condition.GreaterThan<*> -> "> $value"
        is Condition.GreaterThanOrEqual<*> -> ">= $value"
        is Condition.LessThan<*> -> "< $value"
        is Condition.LessThanOrEqual<*> -> "<= $value"
        is Condition.Inside<*> -> "is ${values.joinToString(" or ")}"
        is Condition.NotInside<*> -> "isn't ${values.joinToString(" or ")}"
        is Condition.StringContains -> "contains $value"
        is Condition.GeoDistance -> "is within ${greaterThan.kilometers} km and ${lessThan.kilometers} km"
        is Condition.IfNotNull<*> -> condition.toHumanReadableString()
//        is Condition.IntBitsAnyClear -> TODO()
//        is Condition.IntBitsAnySet -> TODO()
//        is Condition.IntBitsClear -> TODO()
//        is Condition.IntBitsSet -> TODO()
        is Condition.CollectionAllElements<*, *> -> "all items are ${this.condition.toHumanReadableString()}"
        is Condition.CollectionAnyElements<*, *> -> "has any item that ${this.condition.toHumanReadableString()}"
        is Condition.Not<*> -> "not ${condition.toHumanReadableString()}"
        is Condition.RegexMatches -> "matches regex ${this.pattern}"
        else -> toString()
    }
}
