package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.swapView
import com.lightningkite.kiteui.views.direct.swapping
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.IssueTracking
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.nullElement
import kotlinx.serialization.KSerializer

/**
 * Renderers registered by place, drawn where the legacy composites expect a [LegacyRenderer].  Temporary: it goes
 * with [LegacyRenderer] once every renderer has moved.
 */
internal data class PlacesBridge<T>(val viewer: ViewRenderer<T>, val editor: EditRenderer<T>) : LegacyRenderer<T> {
    override val name: String get() = editor.name

    override fun columnWidth(context: RenderContext<T>, module: FormModule): Double? =
        (editor.width(context, module) ?: viewer.width(context, module))?.let { it.px / 1.rem.px }

    override fun form(context: RenderContext<T>, value: MutableReactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit = {
        val writer = this
        with(module) { with(editor) { writer.edit(context, value.validated()) } }
    }

    // A view renderer for T draws a T? too, so a null is drawn here, as the module will draw it once the legacy path goes.
    @Suppress("UNCHECKED_CAST")
    override fun view(context: RenderContext<T>, value: Reactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit = {
        val draw: ElementWriter.CanAddTheme.(Reactive<T>) -> Unit = { shown ->
            val writer = this
            with(module) { with(viewer) { writer.view(context, shown) } }
        }
        if (!context.serializer.descriptor.isNullable) draw(value)
        else swapView {
            swapping(current = { value() == null }) { absent ->
                if (absent) text(viewer.absentText(context))
                else {
                    // The view may read a null once more before the swap replaces it.
                    val stopgap = (context.serializer.nullElement() as KSerializer<Any>).default() as T
                    draw(value.lens { it ?: stopgap })
                }
            }
        }
    }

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

    @Suppress("UNCHECKED_CAST")
    override suspend fun exportTexts(context: RenderContext<T>, values: List<T>, module: FormModule): List<String> {
        val line = context.copy(place = Place.Line)
        if (context.place != Place.Line) return module.select(line).exportTexts(line, values, module)
        val texts = viewer.exportTexts(context, values.filterNotNull() as List<T>, module).iterator()
        return values.map { if (it == null) "" else texts.next() }
    }

    override fun cellView(context: RenderContext<T>, value: Reactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        module.view(context.copy(place = Place.Line), value)

    override fun cellForm(context: RenderContext<T>, value: MutableReactive<T>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        form(context, value, module)
}
