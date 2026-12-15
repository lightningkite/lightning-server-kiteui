@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.centered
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
import com.lightningkite.services.data.titleCase
import com.lightningkite.services.database.VirtualSealed
import com.lightningkite.services.database.VirtualSealedInstance
import com.lightningkite.services.database.VirtualSealedOption
import com.lightningkite.services.database.default
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PolymorphicKind

/** A server's sealed class, known from its schema: which option it is, then that option's own fields. */
internal object VirtualSealedOptionsRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("server-sealed-options")
    override val name = "Options"
    override val intent = "Picks which kind it is from a list, then shows or edits that kind's fields."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 20.rem

    private fun VirtualSealedOption.displayName() = name.substringAfterLast('.').titleCase()

    @Suppress("UNCHECKED_CAST")
    private fun optionContext(context: RenderContext<Any?>, option: VirtualSealedOption): RenderContext<Any?> = context.child(
        (context.serializer as VirtualSealed.Concrete).serializableOptions[option.index].serializer as KSerializer<Any?>,
        context.place, context.location, context.fieldAnnotations,
    )

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val shown = remember { (value() as VirtualSealedInstance).option }
        row {
            centered.text { ::content { shown().displayName() } }
            if (context.place != Place.Line) expanding.swapView {
                swapping(current = { shown() }) { option ->
                    val sub = optionContext(context, option)
                    module.view(sub, value.lens { (it as VirtualSealedInstance).takeIf { it.option.index == option.index }?.value ?: sub.serializer.default() })()
                }
            }
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val serializer = context.serializer as VirtualSealed.Concrete
        val type = value.lens(
            get = { (it as VirtualSealedInstance).option },
            set = { option -> VirtualSealedInstance(option, serializer.serializableOptions[option.index].serializer.default()!!) },
        )
        val shown = remember { type() }
        row {
            centered.sizeConstraints(width = 10.rem).fieldTheme.select {
                bind(type, Constant(serializer.sealed.options.toList())) { it.displayName() }
            }
            expanding.swapView {
                swapping(current = { shown() }) { option ->
                    val sub = optionContext(context, option)
                    module.form(sub, value.lens(
                        get = { (it as VirtualSealedInstance).takeIf { it.option.index == option.index }?.value ?: sub.serializer.default() },
                        set = { VirtualSealedInstance(option, it!!) },
                    ))()
                }
            }
        }
    }
}

internal fun FormModule.registerVirtualSealed() {
    // Told apart by the serializer's class; below a sealed type's own renderer (1), such as a condition's or a
    // modification's.
    val virtualSealed = RendererMatch<Any?>(
        requireKinds = setOf(PolymorphicKind.SEALED),
        requireNullable = false,
        requireOther = { context, _ -> context.serializer is VirtualSealed.Concrete },
        priority = 0.9,
    )
    register(virtualSealed, Place.Line, VirtualSealedOptionsRenderer)
    register(virtualSealed, VirtualSealedOptionsRenderer)
}
