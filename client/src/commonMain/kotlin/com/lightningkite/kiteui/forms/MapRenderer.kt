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
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.default
import com.lightningkite.services.database.mapKeyElement
import com.lightningkite.services.database.mapValueElement
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind

/** A map as how many entries it holds. */
internal object EntryCount : ViewRenderer<Any?> {
    override val id = RendererId("entry-count")
    override val name = "Count"
    override val intent = "Shows how many entries there are."
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float = 0.8f
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        text { ::content { "${(value() as Map<*, *>).size} entries" } }
    }
}

/** Each entry in a card, its key beside its value; editing adds and removes entries. */
internal object MapEntries : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("entries")
    override val name = "Key-value pairs"
    override val intent = "Shows each key beside its value, and adds and removes entries."
    override val drawsLabel = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float = 0.8f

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
        val map = value as MutableReactive<Map<Any?, Any?>>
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
                    for ((entryKey, entryValue) in map()) {
                        val keyLens = map.lens(
                            get = { entryKey },
                            modify = { original, newKey ->
                                if (newKey == entryKey) original
                                else (original - entryKey) + (newKey to (original[entryKey] ?: entryValue))
                            },
                        )
                        val valueLens = map.lens(
                            get = { entryValue },
                            modify = { original, newValue -> original + (entryKey to newValue) },
                        )
                        card.row {
                            expanding.col {
                                subtext("Key")
                                module.form(keyContext, keyLens.validated())()
                            }
                            expanding.col {
                                subtext("Value")
                                module.form(valueContext, valueLens.validated())()
                            }
                            centered.button {
                                icon(Icon.close.copy(width = 1.rem, height = 1.rem), "Remove")
                                onClick { map set (map() - entryKey) }
                            }
                        }
                    }
                }
            }
            button {
                centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add")
                onClick { map set (map() + (keyContext.serializer.default() to valueContext.serializer.default())) }
            }
        }
    }
}

internal fun FormModule.registerMap() {
    register(TypeMatch.kind(StructureKind.MAP), Place.Line, EntryCount)
    register(TypeMatch.kind(StructureKind.MAP), Place.Block, MapEntries)
    register(TypeMatch.kind(StructureKind.MAP), MapEntries)
}
