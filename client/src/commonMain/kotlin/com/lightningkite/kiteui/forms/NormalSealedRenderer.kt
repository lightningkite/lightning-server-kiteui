@file:OptIn(ExperimentalSerializationApi::class, InternalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.atTop
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.serializableOptions
import com.lightningkite.services.database.serializableOptionsIdentify
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.internal.AbstractPolymorphicSerializer

/** A plain Kotlin sealed class: which subclass it is, then that subclass's own fields. */
internal object SealedOptions : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("options")
    override val name = "Options"
    override val intent = "Picks which kind it is from a list, then shows or edits that kind's fields."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 20.rem
    override fun fits(context: RenderContext<Any?>, module: FormModule): Boolean = context.serializer is AbstractPolymorphicSerializer<*>

    private fun optionContext(context: RenderContext<Any?>, option: KSerializer<Any?>): RenderContext<Any?> = RenderContext(
        option, context.fieldAnnotations, context.location, context.place,
        context.enclosing + Enclosure(context.place, id), context.route,
    )

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val serializer = context.serializer
        val options = serializer.serializableOptions!!.toList()
        val shown = remember { serializer.serializableOptionsIdentify(value()) ?: options.first() }
        row {
            text { ::content { shown().serializer.displayName } }
            if (context.place != Place.Line) expanding.swapView {
                swapping(current = { shown() }) { option ->
                    val sub = optionContext(context, option.serializer)
                    module.view(sub, value.lens { if (serializer.serializableOptionsIdentify(it) == option) it else sub.serializer.default() })()
                }
            }
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val serializer = context.serializer
        val options = serializer.serializableOptions!!.toList()
        val type = value.lens(
            get = { serializer.serializableOptionsIdentify(it) ?: options.first() },
            set = { it.serializer.default() },
        )
        val shown = remember { type() }
        row {
            atTop.sizeConstraints(width = 10.rem).fieldTheme.select {
                bind(type, Constant(options)) { it.serializer.displayName }
            }
            expanding.swapView {
                swapping(current = { shown() }) { option ->
                    val sub = optionContext(context, option.serializer)
                    module.form(sub, (value.lens(get = { if (serializer.serializableOptionsIdentify(it) == option) it else sub.serializer.default() }, set = { it }) as MutableReactive<Any?>).validated())()
                }
            }
        }
    }
}

internal fun FormModule.registerNormalSealed() {
    register(kind(PolymorphicKind.SEALED), Place.Line, SealedOptions)
    register(kind(PolymorphicKind.SEALED), SealedOptions)
}
