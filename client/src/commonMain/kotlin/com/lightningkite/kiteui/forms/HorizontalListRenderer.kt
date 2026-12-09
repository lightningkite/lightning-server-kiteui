package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.models.DragData
import com.lightningkite.kiteui.models.DragEvent
import com.lightningkite.kiteui.models.DropTargetDelegate
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.forEachUpdating
import com.lightningkite.kiteui.views.l2.dialog
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.lensByElementAssumingSetNeverManipulates
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.listElement
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer

/**
 * The items side by side as chips, for short ones such as tags.  Each chip shows its item as a line, and editing one
 * opens its editor in a dialog.
 */
internal object HorizontalChips : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("chips")
    override val name = "Side by side"
    override val intent = "Shows the items side by side as chips, each edited in a dialog."
    override val drawsLabel = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 15.rem
    override fun fits(context: RenderContext<Any?>, module: FormModule): Boolean =
        !context.serializer.descriptor.isNullable && !context.serializer.descriptor.isSet

    @Suppress("UNCHECKED_CAST")
    private fun elementContext(context: RenderContext<Any?>, place: Place): RenderContext<Any?> =
        context.elementContext(context.serializer.listElement() as KSerializer<Any?>)
            .copy(place = place, enclosing = context.enclosing + Enclosure(context.place, id))

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val elementContext = elementContext(context, Place.Line)
        col {
            gap = 0.px
            sectionHeading(context)
            text {
                ::shown { (value() as List<*>).isEmpty() }
                content = "Empty"
            }
            scrollingHorizontally.row {
                forEachUpdating(value.lens { it as List<Any?> }) { item ->
                    card.frame { module.view(elementContext, item)() }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val chipContext = elementContext(context, Place.Line)
        val editorContext = elementContext(context, Place.Block)
        val list = value as MutableReactive<List<Any?>>
        col {
            gap = 0.px
            sectionHeading(context)
            text {
                ::shown { list().isEmpty() }
                content = "Empty"
            }
            scrollingHorizontally.row {
                row {
                    forEachUpdating(list.lensByElementAssumingSetNeverManipulates()) { itemLens ->
                        card.row {
                            val mimeType = "x-lskui/${chipContext.serializer.descriptor.serialName.lowercase()}"
                            centered.text("::")
                            ::dragData {
                                val index = itemLens().index()
                                DragData(label = "Item ${index + 1}", mimeType = mimeType, data = index.toString())
                            }
                            dropTargetDelegate = object : DropTargetDelegate {
                                override fun drop(event: DragEvent): Boolean {
                                    return event.data[mimeType]?.let { colStr ->
                                        val otherOldIndex = colStr.toInt()
                                        launch {
                                            val myOldIndex = itemLens().index()
                                            list set list().toMutableList().also { it.add(myOldIndex, it.removeAt(otherOldIndex)) }
                                        }
                                        true
                                    } ?: false
                                }
                            }
                            val item = itemLens.flatten()
                            centered.frame { module.view(chipContext, item)() }
                            button {
                                centered.icon(editIcon, "Edit")
                                onClick { this.context.dialog { _ -> module.form(editorContext, item.validated())() } }
                            }
                            button {
                                centered.icon(Icon.close.copy(width = 1.rem, height = 1.rem), "Remove")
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
                    onClick { list set (list() + chipContext.serializer.default()) }
                }
            }
        }
    }
}
