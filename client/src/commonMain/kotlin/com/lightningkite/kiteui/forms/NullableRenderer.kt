@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.plus
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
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
import kotlinx.serialization.ExperimentalSerializationApi

/** A checkbox for whether there is a value, beside the value's own editor while there is one. */
internal object OptionalValue : EditRenderer<Any?> {
    override val id = RendererId("optional")
    override val name = "Optional"
    override val intent = "Ticks whether there is a value, and edits it when there is."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension? = module.width(context.notNull())?.plus(2.rem)
    override fun fits(context: RenderContext<Any?>, module: FormModule): Boolean = context.serializer.descriptor.isNullable

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val inner = context.notNull()
        row {
            var ifNotNull: Any? = value.state.getOrNull() ?: inner.serializer.default()
            // Ticking or unticking assigns the whole value, which the rules on fields inside it apply to as well.
            val mayToggle = context.location?.let { module.mayAssignAt(it) { if (value() == null) ifNotNull else null } } ?: Constant(true)
            centered.checkbox {
                ::enabled { mayToggle() }
                checked bind value.lens(
                    get = { it != null },
                    modify = { original, checked -> if (checked) (original ?: ifNotNull) else null }
                )
            }
            // Swapped only when the value appears or goes, not on every keystroke, which would lose focus.
            val present = remember {
                val current = value()
                if (current != null) ifNotNull = current
                current != null
            }
            expanding.swapView {
                swapping(current = { present() }) { isPresent ->
                    if (isPresent) module.form(inner, value.lens(get = { it ?: ifNotNull }, set = { it }).validated())()
                    else text("N/A")
                }
            }
        }
    }
}

internal fun FormModule.registerNullable() {
    // Registered before every other editor of nullable values (see defaults), which win over it at the same level.
    register(shape("nullable") { it.isNullable }, OptionalValue)
}
