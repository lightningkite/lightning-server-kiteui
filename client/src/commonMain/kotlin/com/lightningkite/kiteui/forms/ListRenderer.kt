@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.models.DragData
import com.lightningkite.kiteui.models.DragEvent
import com.lightningkite.kiteui.models.DropTargetDelegate
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.ListSemantic
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.forEachUpdating
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.lensByElementAssumingSetNeverManipulates
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.lensing.validation.Issue
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.reportReactive
import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.SortPartSerializer
import com.lightningkite.services.database.default
import com.lightningkite.services.database.listElement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.NothingSerializer
import kotlinx.serialization.descriptors.StructureKind

/** A list or set as how many items it holds. */
internal object ItemCountViewRenderer : ViewRenderer<Any?> {
    override val id = RendererId("item-count")
    override val name = "Count"
    override val intent = "Shows how many items there are."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        text { ::content { "${(value() as Collection<*>).size} items" } }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> =
        context.exportElements(values as List<Collection<Any?>>, module)
}

/**
 * Reports the issues of [part], which has a tree of its own, as one issue of the collection it is part of, each line
 * under [label].
 */
context(scope: CoroutineScope)
internal fun MutableValidated<*>.reportPart(part: MutableValidated<*>, label: ReactiveContext.() -> String) {
    reportReactive {
        val issues = part.issues()
        val name = label()
        if (issues.isEmpty()) null
        else Issue(issues.joinToString("\n") { it.summary }, issues.joinToString("\n") { it.namedUnder(name) })
    }
}

/**
 * An item's editor inside forEachUpdating, which only hides a removed item's row and shows it again for the next one
 * added: without this, the removed item's issues and invalid text would live on in it.
 */
internal fun ElementWriter.CanAddTheme.whilePresent(present: ReactiveContext.() -> Boolean, editor: ViewWriter.() -> Unit) {
    // Swapped only when the item appears or goes, not on every keystroke, which would lose focus.
    val shown = remember(action = present)
    swapView {
        swapping(current = { shown() }) { if (it) editor() }
    }
}

/** Each item in a card, one under another; editing adds, removes and drags them into order. */
internal object ListCardsRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("list")
    override val name = "List"
    override val intent = "Shows each item in a card of its own, one under another."
    override val drawsLabel = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val elementContext = context.elementContext(Place.Card)
        col {
            gap = 0.px
            sectionHeading(context)
            text {
                ::shown { (value() as Collection<*>).isEmpty() }
                content = "Empty"
            }
            themed(ListSemantic).col {
                forEachUpdating(value.lens { (it as Collection<Any?>).toList() }) { item ->
                    card.frame { module.view(elementContext, item)() }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val elementContext = context.elementContext(Place.Block)
        val list = value as MutableReactive<List<Any?>>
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
                        val mimeType = "x-lskui/${elementContext.serializer.descriptor.serialName.lowercase()}"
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
                        val item = itemLens.flatten().validated()
                        value.reportPart(item) { "Item ${itemLens().index() + 1}" }
                        expanding.whilePresent({ itemLens().index() < list().size }) { module.form(elementContext, item)() }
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
                onClick { list set (list() + elementContext.serializer.default()) }
            }
        }
    }
}
