package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.IssueTracking
import com.lightningkite.reactive.lensing.validation.validated

/**
 * Renderers registered by place, drawn where the legacy API expects a [LegacyRenderer].  Temporary: it goes with
 * [LegacyRenderer] once nothing uses that API.
 */
internal data class PlacesBridge<T>(val viewer: ViewRenderer<T>, val editor: EditRenderer<T>) : LegacyRenderer<T> {
    override val name: String get() = editor.name

    override fun columnWidth(context: RenderContext<T>, module: FormModule): Double? =
        module.width(context)?.let { it.px / 1.rem.px }

    override fun form(context: RenderContext<T>, value: MutableReactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        module.form(context, value.validated())

    override fun view(context: RenderContext<T>, value: Reactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        module.view(context, value)

    override fun labeledForm(
        context: RenderContext<T>,
        value: MutableReactive<T>,
        module: FormModule,
        label: String,
        description: String?,
    ): ElementWriter.CanAddTheme.() -> Unit =
        if (editor.drawsLabel) form(context.copy(label = label, description = description), value, module)
        else { { fieldWithoutBorder(label, description, validate = value as? IssueTracking) { form(context, value, module)() } } }

    override fun labeledView(
        context: RenderContext<T>,
        value: Reactive<T>,
        module: FormModule,
        label: String,
        description: String?,
    ): ElementWriter.CanAddTheme.() -> Unit =
        if (viewer.drawsLabel) view(context.copy(label = label, description = description), value, module)
        else { { fieldWithoutBorder(label, description) { view(context, value, module)() } } }

    override suspend fun exportTexts(context: RenderContext<T>, values: List<T>, module: FormModule): List<String> =
        module.exportTexts(context, values)

    override fun cellView(context: RenderContext<T>, value: Reactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        module.view(context.copy(place = Place.Line), value)

    override fun cellForm(context: RenderContext<T>, value: MutableReactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        form(context, value, module)
}
