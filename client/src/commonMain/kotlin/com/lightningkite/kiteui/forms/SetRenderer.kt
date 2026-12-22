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
import com.lightningkite.optics.lensWithBuffer
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.extensions.flatten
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
internal object SetCardsRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("set")
    override val name = "Set"
    override val intent = "Shows each item in turn, and adds and removes them."
    override val drawsLabel = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val writer = this
        with(ListCardsRenderer) { writer.view(context, value) }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val elementContext = context.elementContext(Place.Block)
        // A list, so an item typed on its way through another's value doesn't merge with it.
        val list = (value as MutableValidated<Set<Any?>>).lensWithBuffer(
            read = { it.toList() },
            build = { items -> items.toSet().also { require(it.size == items.size) { "Two items are the same" } } },
        )
        col {
            gap = 0.px
            sectionHeading(context)
            text {
                ::shown { list().isEmpty() }
                content = "Empty"
            }
            themed(ListSemantic).col {
                forEachUpdating(list.lensByElementAssumingSetNeverManipulates()) { itemLens ->
                    card.row {
                        val item = itemLens.flatten().validated()
                        value.reportPart(item) { "Item ${itemLens().index() + 1}" }
                        expanding.whilePresent({ itemLens().index() < list().size }) { module.form(elementContext, item)() }
                        button {
                            icon(Icon.close.copy(width = 1.rem, height = 1.rem), "Remove")
                            onClick {
                                val i = itemLens().index()
                                list set list().filterIndexed { index, _ -> index != i }
                            }
                        }
                    }
                }
            }
            button {
                centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add")
                onClick { list set (list() + elementContext.serializer.default()) }
            }
        }
    }
}
