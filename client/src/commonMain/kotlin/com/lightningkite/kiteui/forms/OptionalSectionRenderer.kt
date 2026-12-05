@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.atStart
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.notNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer

/** A nullable data class as an "Add …" button when absent and a section with "Remove" when present. */
public object OptionalSectionRenderer : Renderer<Any?> {
    override val name: String = "Add / Remove"

    // Only where the inner value is drawn as plain fields: a type with its own renderer (a reference, a range, a
    // coordinate) keeps it, under NullableRenderer's checkbox.
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float {
        val inner = context.serializer.nullElement() ?: return -1f
        if (inner.descriptor.isInline) return -1f
        return if (module.select(RenderContext(inner, context.fieldAnnotations)) == DataClassRenderer) 0.5f else -1f
    }

    @Suppress("UNCHECKED_CAST")
    private fun RenderContext<Any?>.inner(): RenderContext<Any> =
        RenderContext(serializer.nullElement() as KSerializer<Any>, fieldAnnotations, location?.notNull())

    override fun form(context: RenderContext<Any?>, value: MutableReactive<Any?>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        labeledForm(context, value, module, context.displayName, context.description)

    override fun labeledForm(
        context: RenderContext<Any?>,
        value: MutableReactive<Any?>,
        module: FormModule,
        label: String,
        description: String?,
    ): ElementWriter.CanAddTheme.() -> Unit {
        val inner = context.inner()
        return {
            val present = remember { value() != null }
            swapView {
                swapping(current = { present() }) { isPresent ->
                    if (isPresent) col {
                        row {
                            centered.expanding.h4(label)
                            description?.let { centered.textPopover(it).icon(Icon.info.resize(1.rem), "Info") }
                            centered.button {
                                text("Remove")
                                onClick { value set null }
                            }
                        }
                        // Holds the last value while the swap to "Add" catches up with a Remove.
                        var last: Any = value.state.getOrNull() ?: return@col
                        val nonNull = value.validated().lens(get = { (it ?: last).also { last = it } }, set = { it })
                        DataClassRenderer.form(inner, nonNull, module)()
                    }
                    else atStart.button {
                        row {
                            centered.icon(Icon.add.resize(1.rem), "Add")
                            centered.text("Add $label")
                        }
                        onClick {
                            val created = try {
                                inner.serializer.default()
                            } catch (e: Exception) {
                                println("WARN: Could not make a default ${inner.serializer.descriptor.serialName} for \"$label\", so it can't be added. $e")
                                return@onClick
                            }
                            value set created
                        }
                    }
                }
            }
        }
    }

    override fun view(context: RenderContext<Any?>, value: Reactive<Any?>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit {
        val inner = context.inner()
        return {
            swapView {
                swapping(current = { value() != null }) { isPresent ->
                    if (isPresent) {
                        var last: Any? = null
                        DataClassRenderer.view(inner, value.lens { (it ?: last)!!.also { last = it } }, module)()
                    } else notSet()
                }
            }
        }
    }

    override fun labeledView(
        context: RenderContext<Any?>,
        value: Reactive<Any?>,
        module: FormModule,
        label: String,
        description: String?,
    ): ElementWriter.CanAddTheme.() -> Unit {
        val inner = context.inner()
        return {
            swapView {
                swapping(current = { value() != null }) { isPresent ->
                    if (isPresent) {
                        var last: Any? = null
                        DataClassRenderer.labeledView(inner, value.lens { (it ?: last)!!.also { last = it } }, module, label, description)()
                    } else fieldWithoutBorder(label, description) { notSet() }
                }
            }
        }
    }

    override fun cellView(context: RenderContext<Any?>, value: Reactive<Any?>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit =
        NullableRenderer.cellView(context, value, module)

    override fun columnWidth(context: RenderContext<Any?>, module: FormModule): Double? = NullableRenderer.columnWidth(context, module)

    override suspend fun exportText(context: RenderContext<Any?>, value: Any?, module: FormModule): String =
        NullableRenderer.exportText(context, value, module)

    @Suppress("UNCHECKED_CAST")
    private fun <R> FieldLocation<R>.notNull(): FieldLocation<R> = FieldLocation(record, (path as Optic<R, Any?>).notNull)
}

/** The quiet placeholder a read-only view shows for a value that isn't there. */
internal fun ViewWriter.notSet() {
    subtext("Not set")
}

public fun FormModule.registerOptionalSection() {
    register(Selector(), OptionalSectionRenderer)
}
