@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.listElement
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialKind

/** A set of enum values as one checkbox per option, read as the chosen options' names. */
internal object EnumCheckboxes : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("checkboxes")
    override val name = "Checkboxes"
    override val intent = "Ticks any number of the options."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 15.rem
    override fun fits(context: RenderContext<Any?>, module: FormModule): Boolean = !context.serializer.descriptor.isNullable

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val element = context.serializer.listElement()!!
        text {
            ::content {
                val set = value() as Set<Any>
                if (set.isEmpty()) "None" else set.joinToString(", ") { enumDisplayName(element, it) }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> =
        context.exportElements(values as List<Collection<Any?>>, module)

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val element = context.serializer.listElement() as KSerializer<Any?>
        val set = value as MutableReactive<Set<Any?>>
        col {
            for (option in element.enumValues()) {
                row {
                    checkbox {
                        checked bind set.lens(
                            get = { option in it },
                            modify = { original, checked -> if (checked) original + option else original - option },
                        )
                    }
                    text(enumDisplayName(element, option!!))
                }
            }
        }
    }
}

internal fun FormModule.registerEnumSet() {
    val enumSet = shape("enum set") { it.isSet && it.getElementDescriptor(0).kind == SerialKind.ENUM }
    register(enumSet, Place.Line, EnumCheckboxes)
    register(enumSet, Place.Block, EnumCheckboxes)
    register(enumSet, EnumCheckboxes)
}
