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
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.lensByElementAssumingSetNeverManipulates
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.mapKeyElement
import com.lightningkite.services.database.mapValueElement
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind

/** A map as how many entries it holds. */
internal object EntryCountViewRenderer : ViewRenderer<Any?> {
    override val id = RendererId("entry-count")
    override val name = "Count"
    override val intent = "Shows how many entries there are."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        text { ::content { "${(value() as Map<*, *>).size} entries" } }
    }
}

/** Each entry in a card, its key beside its value; editing adds and removes entries. */
internal object MapEntriesRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("entries")
    override val name = "Key-value pairs"
    override val intent = "Shows each key beside its value, and adds and removes entries."
    override val drawsLabel = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    @Suppress("UNCHECKED_CAST")
    private fun partContexts(context: RenderContext<Any?>): Pair<RenderContext<Any?>, RenderContext<Any?>> =
        context.child(context.serializer.mapKeyElement() as KSerializer<Any?>, context.place, location = null) to
            context.child(context.serializer.mapValueElement() as KSerializer<Any?>, context.place, location = null)

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val (keyContext, valueContext) = partContexts(context)
        val map = value as Reactive<Map<Any?, Any?>>
        col {
            gap = 0.px
            sectionHeading(context)
            text {
                ::shown { map().isEmpty() }
                content = "Empty"
            }
            themed(ListSemantic).col {
                reactive {
                    clearChildren()
                    for ((key, entryValue) in map()) {
                        card.row {
                            expanding.col {
                                subtext("Key")
                                module.view(keyContext, Constant(key))()
                            }
                            expanding.col {
                                subtext("Value")
                                module.view(valueContext, Constant(entryValue))()
                            }
                        }
                    }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val (keyContext, valueContext) = partContexts(context)
        // A list, so a key typed on its way through another's doesn't replace that entry.
        val entries = (value as MutableValidated<Map<Any?, Any?>>).lensWithBuffer(
            read = { it.toList() },
            build = { entries -> entries.toMap().also { require(it.size == entries.size) { "Two entries have the same key" } } },
        )
        col {
            gap = 0.px
            sectionHeading(context)
            text {
                ::shown { entries().isEmpty() }
                content = "Empty"
            }
            themed(ListSemantic).col {
                forEachUpdating(entries.lensByElementAssumingSetNeverManipulates()) { entryLens ->
                    card.row {
                        val entry = entryLens.flatten()
                        val key = entry.lens(get = { it.first }, modify = { old, new -> new to old.second }).validated()
                        val entryValue = entry.lens(get = { it.second }, modify = { old, new -> old.first to new }).validated()
                        value.reportPart(key) { "Entry ${entryLens().index() + 1} Key" }
                        value.reportPart(entryValue) { "Entry ${entryLens().index() + 1} Value" }
                        expanding.whilePresent({ entryLens().index() < entries().size }) {
                            row {
                                expanding.col {
                                    subtext("Key")
                                    module.form(keyContext, key)()
                                }
                                expanding.col {
                                    subtext("Value")
                                    module.form(valueContext, entryValue)()
                                }
                            }
                        }
                        centered.button {
                            icon(Icon.close.copy(width = 1.rem, height = 1.rem), "Remove")
                            onClick {
                                val i = entryLens().index()
                                entries set entries().filterIndexed { index, _ -> index != i }
                            }
                        }
                    }
                }
            }
            button {
                centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add")
                onClick { entries set (entries() + (keyContext.serializer.default() to valueContext.serializer.default())) }
            }
        }
    }
}

internal fun FormModule.registerMap() {
    val map = RendererMatch<Any?>(requireKinds = setOf(StructureKind.MAP), requireNullable = false, priority = 0.8)
    register(map, Place.Line, EntryCountViewRenderer)
    register(map, Place.Block, MapEntriesRenderer)
    register(map, MapEntriesRenderer)
}
