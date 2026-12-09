@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.rem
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

/** An enum as its display name, picked from a dropdown; a nullable enum offers "N/A" too. */
internal object Dropdown : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("dropdown")
    override val name = "Dropdown"
    override val intent = "Shows the option's name and picks one from a list."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 15.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        text { ::content { enumDisplayName(context.serializer, value()!!) } }
    }

    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> =
        values.map { enumDisplayName(context.serializer, it!!) }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val entries = (context.serializer.nullElement() ?: context.serializer).enumValues()
        val options = Constant(if (context.serializer.descriptor.isNullable) listOf(null) + entries else entries)
        fieldTheme.select {
            bind(value, options) { if (it == null) "N/A" else enumDisplayName(context.serializer, it) }
        }
    }
}

internal fun FormModule.registerEnum() {
    register(kind(SerialKind.ENUM), Place.Line, Dropdown)
    register(kind(SerialKind.ENUM), Dropdown)
    // Beats the optional value's checkbox, as it offers "N/A" itself.
    register(shape("nullable enum") { it.isNullable && it.kind == SerialKind.ENUM }, Dropdown)
}
