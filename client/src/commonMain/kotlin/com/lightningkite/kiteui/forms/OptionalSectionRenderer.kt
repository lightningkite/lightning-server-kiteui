@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.atStart
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.nullElement
import kotlinx.serialization.ExperimentalSerializationApi

/**
 * A nullable record as an "Add …" button when absent and its fields under a heading with "Remove" when present.  Only
 * where the record is edited as plain fields: a type with its own editor (a range, a coordinate) keeps it, under the
 * optional value's checkbox.
 */
internal object OptionalSection : EditRenderer<Any?> {
    override val id = RendererId("add-remove")
    override val name = "Add / Remove"
    override val intent = "Adds the section when it is absent and removes it when it is there."
    override val drawsLabel = true
    override fun fits(context: RenderContext<Any?>, module: FormModule): Boolean {
        val inner = context.serializer.nullElement() ?: return false
        return !inner.descriptor.isInline && module.editRenderer(context.notNull()) is Fields
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val label = context.label ?: context.displayName
        val inner = context.notNull().copy(label = null, description = null)
        // Add and Remove assign the whole section, which the rules on the fields inside it apply to as well.
        val created = try {
            inner.serializer.default()
        } catch (e: Exception) {
            println("WARN: Could not make a default ${inner.serializer.descriptor.serialName} for \"$label\", so it can't be added. $e")
            null
        }
        val mayRemove = context.location?.let { module.mayAssignAt(it) { null } } ?: Constant(true)
        val mayAdd = when {
            created == null -> Constant(false)
            else -> context.location?.let { module.mayAssignAt(it) { created } } ?: Constant(true)
        }
        val present = remember { value() != null }
        swapView {
            swapping(current = { present() }) { isPresent ->
                if (isPresent) col {
                    row {
                        centered.expanding.h4(label)
                        context.description?.let { centered.textPopover(it).icon(Icon.info.resize(1.rem), "Info") }
                        centered.shownWhen { mayRemove() }.button {
                            text("Remove")
                            onClick { value set null }
                        }
                    }
                    // Holds the last value while the swap to "Add" catches up with a Remove.
                    var last: Any? = value.state.getOrNull() ?: return@col
                    val nonNull = value.lens(get = { (it ?: last).also { last = it } }, set = { it })
                    module.form(inner, nonNull.validated())()
                }
                else col {
                    atStart.shownWhen { mayAdd() }.button {
                        row {
                            centered.icon(Icon.add.resize(1.rem), "Add")
                            centered.text("Add $label")
                        }
                        onClick { value set created }
                    }
                    shownWhen { !mayAdd() }.fieldWithoutBorder(label, context.description) { subtext("Not set") }
                }
            }
        }
    }
}

internal fun FormModule.registerOptionalSection() {
    register(shape("nullable") { it.isNullable }, OptionalSection)
}
