@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.ListSemantic
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.forEachUpdating
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.lensByElementAssumingSetNeverManipulates
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.listElement
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind

/** A set's descriptor is a LIST; only its serial name ("kotlin.collections.LinkedHashSet") says it is a set. */
internal val SerialDescriptor.isSet: Boolean get() = kind == StructureKind.LIST && "Set" in serialName

/** Each item in a card, as a list shows them; editing adds and removes them, with no order to keep. */
internal object SetCards : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("set")
    override val name = "Set"
    override val intent = "Shows each item in turn, and adds and removes them."
    override val drawsLabel = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem
    override fun fits(context: RenderContext<Any?>, module: FormModule): Boolean = !context.serializer.descriptor.isNullable

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val writer = this
        with(ListCards) { writer.view(context, value) }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val elementContext = context.elementContext(context.serializer.listElement() as KSerializer<Any?>)
            .copy(enclosing = context.enclosing + Enclosure(context.place, id))
        val set = value as MutableReactive<Set<Any?>>
        col {
            gap = 0.px
            sectionHeading(context)
            text {
                ::shown { set().isEmpty() }
                content = "Empty"
            }
            themed(ListSemantic).col {
                forEachUpdating(set.lens(get = { it.toList() }, set = { it.toSet() }).lensByElementAssumingSetNeverManipulates()) { itemLens ->
                    card.row {
                        expanding.frame { module.form(elementContext, itemLens.flatten().validated())() }
                        button {
                            icon(Icon.close.copy(width = 1.rem, height = 1.rem), "Remove")
                            onClick { set set (set() - itemLens()) }
                        }
                    }
                }
            }
            button {
                centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add")
                onClick { set set (set() + elementContext.serializer.default()) }
            }
        }
    }
}

internal fun FormModule.registerSet() {
    val set = shape("set") { it.isSet }
    register(set, Place.Block, SetCards)
    register(set, SetCards)
}
