@file:OptIn(ExperimentalSerializationApi::class)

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
import com.lightningkite.services.database.MySealedClassSerializerInterface
import com.lightningkite.services.database.default
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind

/** A sealed class serialized by [MySealedClassSerializerInterface]: which option it is, then that option's own fields. */
internal object MySealedOptionsRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("options")
    override val name = "Options"
    override val intent = "Picks which kind it is from a list, then shows or edits that kind's fields."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 20.rem

    @Suppress("UNCHECKED_CAST")
    private fun options(context: RenderContext<Any?>) = (context.serializer as MySealedClassSerializerInterface<Any>).options

    @Suppress("UNCHECKED_CAST")
    private fun optionContext(context: RenderContext<Any?>, option: KSerializer<*>): RenderContext<Any?> =
        context.child(option as KSerializer<Any?>, context.place, context.location, context.fieldAnnotations)

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val options = options(context)
        val shown = remember { options.find { it.isInstance(value()!!) } ?: options.first() }
        row {
            text { ::content { shown().serializer.displayName } }
            if (context.place != Place.Line) expanding.swapView {
                swapping(current = { shown() }) { option ->
                    val sub = optionContext(context, option.serializer)
                    module.view(sub, value.lens { if (option.isInstance(it!!)) it else sub.serializer.default() })()
                }
            }
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val options = options(context)
        val type = value.lens(
            get = { options.find { o -> o.isInstance(it!!) } ?: options.first() },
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
                    module.form(sub, value.lens(get = { if (option.isInstance(it!!)) it else sub.serializer.default() }, set = { it }))()
                }
            }
        }
    }
}

internal fun FormModule.registerMySealed() {
    // Its descriptor is a CLASS, like a data class's; the serializer's class tells them apart.  Below a sealed type's
    // own renderer (1), such as a condition's or a modification's.
    val mySealed = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.CLASS),
        requireNullable = false,
        requireOther = { context, _ -> context.serializer is MySealedClassSerializerInterface<*> },
        priority = 0.9,
    )
    register(mySealed, Place.Line, MySealedOptionsRenderer)
    register(mySealed, MySealedOptionsRenderer)
}
