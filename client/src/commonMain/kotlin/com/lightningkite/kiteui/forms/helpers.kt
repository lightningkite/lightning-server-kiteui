package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.SubtextSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.kiteui.views.l2.errorText
import com.lightningkite.kiteui.views.l2.field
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
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.services.database.Condition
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

public fun ElementWriter.CanAddTheme.subrendererSelector(
    selectedRenderer: MutableReactive<LegacyRenderer<Any?>>,
    elementRenderers: List<LegacyRenderer<Any?>>
) {
    themed(SubtextSemantic).row {
        expanding.space()
        sizeConstraints(width = 0.75.rem).select {
            bind(selectedRenderer, Constant(elementRenderers)) { it.name }
        }
    }
}
/**
 * Renders a labeled field with an optional description info icon.
 *
 * When description is provided, shows a small info icon next to the label
 * that displays the description in a popover when clicked.
 */
public inline fun ElementWriter.fieldWithDescription(label: String, description: String?, content: ElementWriter.CanAddTheme.() -> Unit) {
    if (description == null) {
        // No description - use standard field layout
        field(label, content)
    } else {
        // Has description - show info icon next to label
        col {
            themeChoice += LabelGapSemantic
            row {
                gap = 0.25.rem
                themed(LabelSemantic).text(label)
                textPopover(description).icon(Icon.info.resize(1.rem), "Info")
            }
            fieldTheme.content()
        }
    }
}


/**
 * Render a read-only view of the given type.
 *
 * @param context The FormModule containing renderer configuration (named 'context' for API compatibility)
 * @param serializer The KSerializer for the type being displayed
 * @param readable The reactive data source
 * @param annotations Optional field annotations to pass to the renderer
 */
public fun <T> ElementWriter.CanAddTheme.view(
    context: FormModule,
    serializer: KSerializer<T>,
    readable: Reactive<T>,
    annotations: List<SerializableAnnotation> = emptyList()
) {
    val renderContext = RenderContext(serializer, annotations)
    context.view(renderContext, readable)()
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
 * Render a compact editable cell (for tables).
 */
public inline fun <reified T> ElementWriter.CanAddTheme.cellForm(module: FormModule, value: MutableReactive<T>): Unit = cellForm(module, serializer(), value)

/**
 * Render a compact read-only cell (for tables).
 */
public inline fun <reified T> ElementWriter.CanAddTheme.cellView(module: FormModule, value: Reactive<T>): Unit = cellView(module, serializer(), value)

/**
 * Render an editable form with its label.
 *
 * When [FormModule.enableRendererSwitching] is true, shows a dropdown to switch renderers.
 *
 * @param description Optional description text shown via info icon popover
 */
public inline fun <reified T> ElementWriter.CanAddTheme.labeledForm(module: FormModule, value: MutableReactive<T>, label: String, description: String? = null): Unit = labeledForm(module, serializer(), value, label, description)

/**
 * Render a read-only view with its label.
 *
 * When [FormModule.enableRendererSwitching] is true, shows a dropdown to switch renderers.
 *
 * @param description Optional description text shown via info icon popover
 */
public inline fun <reified T> ElementWriter.CanAddTheme.labeledView(module: FormModule, value: Reactive<T>, label: String, description: String? = null): Unit = labeledView(module, serializer(), value, label, description)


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
 * Render a compact editable cell (for tables).
 */
public fun <T> ElementWriter.CanAddTheme.cellForm(module: FormModule, serializer: KSerializer<T>, value: MutableReactive<T>) {
    val context = RenderContext(serializer)
    module.cellForm(context, value)(this)
}

/**
 * Render a compact read-only cell (for tables).
 */
public fun <T> ElementWriter.CanAddTheme.cellView(module: FormModule, serializer: KSerializer<T>, value: Reactive<T>) {
    val context = RenderContext(serializer)
    module.cellView(context, value)(this)
}

/**
 * Render an editable form with its label.
 *
 * When [FormModule.enableRendererSwitching] is true, shows a dropdown to switch renderers.
 *
 * @param description Optional description text shown via info icon popover
 */
public fun <T> ElementWriter.CanAddTheme.labeledForm(module: FormModule, serializer: KSerializer<T>, value: MutableReactive<T>, label: String, description: String? = null) {
    val context = RenderContext(serializer)
    module.labeledFormWithSwitcher(context, value, label, description ?: context.annotationString(Annotations.Description, "text"))(this)
}

/**
 * Render a read-only view with its label.
 *
 * When [FormModule.enableRendererSwitching] is true, shows a dropdown to switch renderers.
 *
 * @param description Optional description text shown via info icon popover
 */
public fun <T> ElementWriter.CanAddTheme.labeledView(module: FormModule, serializer: KSerializer<T>, value: Reactive<T>, label: String, description: String? = null) {
    val context = RenderContext(serializer)
    module.labeledViewWithSwitcher(context, value, label, description ?: context.annotationString(Annotations.Description, "text"))(this)
}


/**
 * Converts a Condition into a human-readable string for display.
 * Used in the UI to show users what filters are currently applied.
 */
public fun Condition<*>.friendly(): String {
    return when (this) {
        Condition.Always -> "All"
        is Condition.And<*> -> conditions.joinToString(" and ") { it.friendly() }
        is Condition.Or<*> -> conditions.joinToString(" or ") { it.friendly() }
        Condition.Never -> "None"
        is Condition.OnField<*, *> -> this.key.displayName.lowercase() + " " + condition.friendly()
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
        is Condition.IfNotNull<*> -> condition.friendly()
//        is Condition.IntBitsAnyClear -> TODO()
//        is Condition.IntBitsAnySet -> TODO()
//        is Condition.IntBitsClear -> TODO()
//        is Condition.IntBitsSet -> TODO()
        is Condition.CollectionAllElements<*, *> -> "all items are ${this.condition.friendly()}"
        is Condition.CollectionAnyElements<*, *> -> "has any item that ${this.condition.friendly()}"
        is Condition.Not<*> -> "not ${condition.friendly()}"
        is Condition.RegexMatches -> "matches regex ${this.pattern}"
        else -> toString()
    }
}
