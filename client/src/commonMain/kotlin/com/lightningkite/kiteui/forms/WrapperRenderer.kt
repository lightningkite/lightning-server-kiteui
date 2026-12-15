@file:OptIn(ExperimentalSerializationApi::class, ExperimentalLightningServer::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.data.ExperimentalLightningServer
import com.lightningkite.services.database.WrappingSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer

/**
 * A [WrappingSerializer]'s value, such as a condition's `Equal`, drawn and edited as the value it wraps.  Such a
 * serializer isn't inline: its descriptor forwards everything, kind included, to the wrapped type's.
 */
internal object WrappedRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("wrapped")
    override val name = "Value"
    override val intent = "Shows and edits the value it wraps, as that value's own renderer does."

    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension? = module.width(inner(context).second)

    @Suppress("UNCHECKED_CAST")
    private fun inner(context: RenderContext<Any?>): Pair<WrappingSerializer<Any?, Any?>, RenderContext<Any?>> {
        val wrapper = context.serializer as WrappingSerializer<Any?, Any?>
        return wrapper to context.child(wrapper.getDeferred(), context.place, context.location, context.fieldAnnotations)
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val (wrapper, inner) = inner(context)
        module.view(inner, value.lens { wrapper.inner(it) })()
    }

    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> {
        val (wrapper, inner) = inner(context)
        return module.exportTexts(inner, values.map { wrapper.inner(it) })
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val (wrapper, inner) = inner(context)
        module.form(inner, value.lens(get = { wrapper.inner(it) }, set = { wrapper.outer(it) }))()
    }
}

internal fun FormModule.registerWrapper() {
    // Told apart by the serializer's class.  Above every renderer matched by kind (at most 1.2), since its descriptor
    // reports the kind and nullability of what it wraps.
    val wrapper = RendererMatch<Any?>(requireOther = { context, _ -> context.serializer is WrappingSerializer<*, *> }, priority = 1.5)
    register(wrapper, Place.Line, WrappedRenderer)
    register(wrapper, WrappedRenderer)
}
