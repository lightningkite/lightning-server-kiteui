package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Align
import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.TextFormat
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.models.reformat
import com.lightningkite.kiteui.models.toStringNoExponential
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.optics.lensWithBuffer
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.data.Multiline
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

// ===== Boolean =====

internal object YesNoViewRenderer : ViewRenderer<Boolean> {
    override val id = RendererId("yes-no")
    override val name = "Yes or no"
    override val intent = "Shows a tick or a cross."
    override fun width(context: RenderContext<Boolean>, module: FormModule): Dimension = 3.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Boolean>, value: Reactive<Boolean>) {
        text { ::content { if (value()) "✓" else "✗" } }
    }

    override suspend fun exportTexts(context: RenderContext<Boolean>, values: List<Boolean>, module: FormModule): List<String> =
        values.map { if (it) "Yes" else "No" }
}

internal object CheckboxEditRenderer : EditRenderer<Boolean> {
    override val id = RendererId("checkbox")
    override val name = "Checkbox"
    override val intent = "Ticks a yes-or-no answer, with its label beside the box."
    override val drawsLabel = true
    override fun width(context: RenderContext<Boolean>, module: FormModule): Dimension = 3.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Boolean>, value: MutableValidated<Boolean>) {
        row {
            centered.checkbox { checked bind value }
            context.label?.let { centered.text(it) }
            context.description?.let { centered.textPopover(it).icon(Icon.info.copy(width = 1.rem, height = 1.rem), "Info") }
        }
    }
}

internal object YesNoNotApplicableEditRenderer : EditRenderer<Boolean?> {
    override val id = RendererId("yes-no-na")
    override val name = "Yes, no or N/A"
    override val intent = "Picks yes, no, or not applicable when the answer may be left out."
    override fun width(context: RenderContext<Boolean?>, module: FormModule): Dimension = 5.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Boolean?>, value: MutableValidated<Boolean?>) {
        fieldTheme.select {
            bind(value, Constant(listOf(null, true, false))) {
                when (it) {
                    true -> "Yes"
                    false -> "No"
                    null -> "N/A"
                }
            }
        }
    }
}

// ===== String =====

internal object TextViewRenderer : ViewRenderer<String> {
    override val id = RendererId("text")
    override val name = "Text"
    override val intent = "Shows and types a line of text."
    override fun width(context: RenderContext<String>, module: FormModule): Dimension? =
        context.averageLength?.let { (it.coerceAtMost(50) * 0.6).coerceAtLeast(8.0).rem }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<String>, value: Reactive<String>) {
        text { ::content { value() } }
    }
}

// Longer limits than this, and text with no limit, take the form's width.
private const val MAX_SIZED_TEXT = 60

internal object TextInputEditRenderer : EditRenderer<String> {
    override val id = TextViewRenderer.id
    override val name = TextViewRenderer.name
    override val intent = TextViewRenderer.intent
    override fun width(context: RenderContext<String>, module: FormModule): Dimension? =
        context.maxLength?.takeIf { it <= MAX_SIZED_TEXT }?.let { inputWidthFor(it) }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<String>, value: MutableValidated<String>) {
        fieldTheme.textInput {
            content bind value
            context.hint?.let { hint = it }
        }
    }
}

/**
 * An input wide enough to show [characters] characters of ordinary text without cutting any off, at least 5rem.  Wide
 * letters (W, M) take more than the 0.6rem allowed for each; a value of them alone may still scroll.
 */
internal fun inputWidthFor(characters: Int): Dimension = (characters * 0.6 + 2.0).coerceAtLeast(5.0).rem

internal object MultilineTextRenderer : ViewRenderer<String>, EditRenderer<String> {
    override val id = RendererId("multiline")
    override val name = "Multiline text"
    override val intent = "Shows and types text that runs over several lines."

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<String>, value: Reactive<String>) {
        text {
            ::content { value() }
            wraps = true
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<String>, value: MutableValidated<String>) {
        // About 70 characters a line, and as many lines as the limit suggests: a tweet's 280 gets three, a page eight.
        val lines = ((context.maxLength ?: 1000) / 150).coerceIn(3, 8)
        col {
            sizeConstraints(maxWidth = 42.rem, height = (lines * 1.5 + 1).rem).fieldTheme.textArea {
                content bind value
                context.hint?.let { hint = it }
            }
        }
    }
}

internal object FirstLineViewRenderer : ViewRenderer<String> {
    override val id = RendererId("first-line")
    override val name = "First line"
    override val intent = "Shows the first line of long text, cut short to fit a cell."
    override fun width(context: RenderContext<String>, module: FormModule): Dimension = 30.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<String>, value: Reactive<String>) {
        text {
            ::content { value().substringBefore('\n') }
            wraps = false
            ellipsis = true
        }
    }
}

// ===== Numbers =====

internal class NumberViewRenderer<T : Any>(
    override val id: RendererId,
    override val name: String,
    private val width: Dimension,
    private val format: (T) -> String,
) : ViewRenderer<T> {
    override val intent = "Shows a number with thousands separators."
    override fun width(context: RenderContext<T>, module: FormModule): Dimension = width

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<T>, value: Reactive<T>) {
        text { ::content { format(value()) } }
    }
}

/** A number input, where [build] turns what was typed into the value or throws to say what is wrong with it. */
internal class NumberInputEditRenderer<T>(
    override val id: RendererId,
    override val name: String,
    private val width: Dimension,
    private val read: (T) -> Double?,
    private val build: (Double?) -> T,
) : EditRenderer<T> {
    override val intent = "Types a number."
    override fun width(context: RenderContext<T>, module: FormModule): Dimension = width

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<T>, value: MutableValidated<T>) {
        fieldTheme.numberInput {
            align = Align.End
            content bind value.lensWithBuffer(read, build)
        }
    }
}

private fun Double.whole(): Double = takeIf { it % 1.0 == 0.0 } ?: throw IllegalArgumentException("Enter a whole number")

// toInt and toLong turn a number out of range into the closest one in it.
private fun Double.wholeInt(): Int =
    if (whole() in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) toInt()
    else throw IllegalArgumentException("Must be from ${Int.MIN_VALUE} to ${Int.MAX_VALUE}")

// Long.MAX_VALUE.toDouble() is one more than a Long holds.
private fun Double.wholeLong(): Long =
    if (whole() >= Long.MIN_VALUE.toDouble() && this < Long.MAX_VALUE.toDouble()) toLong()
    else throw IllegalArgumentException("Must be from ${Long.MIN_VALUE} to ${Long.MAX_VALUE}")

// ===== Registration =====

internal fun FormModule.registerPrimitives() {
    register(RendererMatch.type(Boolean.serializer()), Place.Line, YesNoViewRenderer)
    register(RendererMatch.type(Boolean.serializer()), CheckboxEditRenderer)
    register(RendererMatch.type(Boolean.serializer().nullable), YesNoNotApplicableEditRenderer)

    register(RendererMatch.type(String.serializer()), Place.Line, TextViewRenderer)
    register(RendererMatch.type(String.serializer()), TextInputEditRenderer)
    // Above plain text, which matches the same field.
    val multiline = RendererMatch.type(String.serializer()).copy(requireAnnotations = setOf(Multiline::class), priority = 2.0)
    register(multiline, Place.Line, FirstLineViewRenderer)
    register(multiline, Place.Block, MultilineTextRenderer)
    register(multiline, MultilineTextRenderer)

    val wholeNumber = RendererId("number")
    val decimal = RendererId("decimal")
    register(RendererMatch.type(Int.serializer()), Place.Line, NumberViewRenderer<Int>(wholeNumber, "Number", 10.rem) { TextFormat.Integer.reformat(it.toString()) })
    register(RendererMatch.type(Int.serializer()), NumberInputEditRenderer(wholeNumber, "Number", 10.rem, { it.toDouble() }, { (it ?: throw IllegalArgumentException("Enter a whole number")).wholeInt() }))
    register(RendererMatch.type(Int.serializer().nullable), NumberInputEditRenderer(wholeNumber, "Number", 10.rem, { it?.toDouble() }, { it?.wholeInt() }))
    register(RendererMatch.type(Long.serializer()), Place.Line, NumberViewRenderer<Long>(wholeNumber, "Number", 12.rem) { TextFormat.Integer.reformat(it.toString()) })
    register(RendererMatch.type(Long.serializer()), NumberInputEditRenderer(wholeNumber, "Number", 12.rem, { it.toDouble() }, { (it ?: throw IllegalArgumentException("Enter a whole number")).wholeLong() }))
    register(RendererMatch.type(Long.serializer().nullable), NumberInputEditRenderer(wholeNumber, "Number", 12.rem, { it?.toDouble() }, { it?.wholeLong() }))
    register(RendererMatch.type(Double.serializer()), Place.Line, NumberViewRenderer<Double>(decimal, "Decimal", 12.rem) { TextFormat.Decimal.reformat(it.toStringNoExponential()) })
    register(RendererMatch.type(Double.serializer()), NumberInputEditRenderer(decimal, "Decimal", 12.rem, { it }, { it ?: throw IllegalArgumentException("Enter a number") }))
    register(RendererMatch.type(Double.serializer().nullable), NumberInputEditRenderer(decimal, "Decimal", 12.rem, { it }, { it }))
}
