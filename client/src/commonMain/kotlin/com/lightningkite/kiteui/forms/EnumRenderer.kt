@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.reactive.extensions.equalTo
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.SerializableAnnotationValue
import com.lightningkite.services.database.VirtualEnumValue
import com.lightningkite.services.database.getElementSerializableAnnotations
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.data.titleCase
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialKind

/** An enum value's @DisplayName, or its name title-cased; a server's enum value is read from its schema the same way. */
internal fun enumDisplayName(serializer: KSerializer<*>, value: Any): String {
    val enum = serializer.nullElement() ?: serializer
    return (value as? VirtualEnumValue)?.let {
        it.enum.options[it.index].let { option ->
            option.annotations.find { it.fqn == Annotations.DisplayName }?.values?.get("text")
                ?.let { it as? SerializableAnnotationValue.StringValue }?.value
                ?: option.name.titleCase()
        }
    }
        ?: (value as? Enum<*>)?.let {
            enum.getElementSerializableAnnotations(it.ordinal)
                .find { it.fqn == Annotations.DisplayName }?.values?.get("text")
                ?.let { it as? SerializableAnnotationValue.StringValue }?.value
                ?: it.name.titleCase()
        }
        ?: value.toString().titleCase()
}

/** An enum value as its display name. */
internal object EnumName : ViewRenderer<Any?> {
    override val id = RendererId("dropdown")
    override val name = "Dropdown"
    override val intent = "Shows the option's name and picks one from a list."
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float = 0.9f
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 15.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        text { ::content { enumDisplayName(context.serializer, value()!!) } }
    }

    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> =
        values.map { enumDisplayName(context.serializer, it!!) }
}

/** An enum picked from a dropdown as wide as its longest option; a nullable enum offers "N/A" too. */
internal object Dropdown : EditRenderer<Any?> {
    override val id = EnumName.id
    override val name = EnumName.name
    override val intent = EnumName.intent
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float = 0.9f
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension {
        val longest = options(context).maxOfOrNull { label(context, it).length } ?: 0
        // The select's arrow takes about three characters more.
        return inputWidthFor(longest + 3)
    }

    private fun options(context: RenderContext<Any?>): List<Any?> {
        val entries = (context.serializer.nullElement() ?: context.serializer).enumValues()
        return if (context.serializer.descriptor.isNullable) listOf(null) + entries else entries
    }

    private fun label(context: RenderContext<Any?>, option: Any?): String =
        if (option == null) "N/A" else enumDisplayName(context.serializer, option)

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        fieldTheme.select {
            bind(value, Constant(options(context))) { label(context, it) }
        }
    }
}

// The most buttons a row holds, and the longest label one may have, before the dropdown is the better choice.
private const val MAX_SEGMENTS = 5
private const val MAX_SEGMENT_LABEL = 12

/** A few short options as a row of buttons, one pressed; a nullable enum's row starts with "None". */
internal object Segmented : EditRenderer<Any?> {
    override val id = RendererId("segmented")
    override val name = "Buttons"
    override val intent = "Picks one of a few short options, each a button."

    private fun entries(context: RenderContext<Any?>): List<Any?> = (context.serializer.nullElement() ?: context.serializer).enumValues()

    private fun options(context: RenderContext<Any?>): List<Any?> =
        if (context.serializer.descriptor.isNullable) listOf(null) + entries(context) else entries(context)

    private fun label(context: RenderContext<Any?>, option: Any?): String =
        if (option == null) "None" else enumDisplayName(context.serializer, option)

    // Above the dropdown (0.9) where a row of buttons holds the options.
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float? {
        val entries = entries(context)
        val fits = entries.size <= MAX_SEGMENTS && entries.all { enumDisplayName(context.serializer, it!!).length <= MAX_SEGMENT_LABEL }
        return if (fits) 1f else null
    }

    // Each label with a button's padding, about three characters.
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension =
        inputWidthFor(options(context).sumOf { label(context, it).length + 3 })

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        row {
            gap = 0.px
            for (option in options(context)) {
                expanding.radioToggleButton {
                    centered.text(label(context, option))
                    checked bind value.equalTo(option)
                }
            }
        }
    }
}

internal fun FormModule.registerEnum() {
    register(TypeMatch.kind(SerialKind.ENUM), Place.Line, EnumName)
    register(TypeMatch.kind(SerialKind.ENUM), Dropdown)
    register(TypeMatch.kind(SerialKind.ENUM), Segmented)
    // Each offers "N/A" or "None" itself, so it, rather than the optional value's checkbox, edits a nullable enum.
    val nullableEnum = TypeMatch.shape("nullable enum") { it.isNullable && it.kind == SerialKind.ENUM }
    register(nullableEnum, Dropdown)
    register(nullableEnum, Segmented)
}
