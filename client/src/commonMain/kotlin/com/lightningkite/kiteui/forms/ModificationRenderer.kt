@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.centeredVertically
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModificationSerializer
import com.lightningkite.services.database.MySealedClassSerializer
import com.lightningkite.services.database.default
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.NothingSerializer

/** A modification built by picking each part's kind ("set to", "add"), then filling in what that kind needs. */
internal object ModificationFillIn : ViewRenderer<Modification<Any?>>, EditRenderer<Modification<Any?>> {
    override val id = RendererId("fill-in-the-blank")
    override val name = "Fill in the blank"
    override val intent = "Builds a change a part at a time: what to do, then the value to do it with."
    override fun width(context: RenderContext<Modification<Any?>>, module: FormModule): Dimension = 20.rem
    override fun fits(context: RenderContext<Modification<Any?>>, module: FormModule): Boolean = context.serializer is ModificationSerializer<*>

    private val wording: Map<String, String> = mapOf(
        Modification.Nothing.serializer().descriptor.serialName to "no change",
        Modification.Chain.serializer(NothingSerializer()).descriptor.serialName to "multiple",
        Modification.IfNotNull.serializer(NothingSerializer()).descriptor.serialName to "if present",
        Modification.Assign.serializer(NothingSerializer()).descriptor.serialName to "set to",
        Modification.CoerceAtMost.serializer(NothingSerializer()).descriptor.serialName to "cap at",
        Modification.CoerceAtLeast.serializer(NothingSerializer()).descriptor.serialName to "floor at",
        Modification.Increment.serializer(NothingSerializer()).descriptor.serialName to "add",
        Modification.Multiply.serializer(NothingSerializer()).descriptor.serialName to "multiply by",
        Modification.ListAppend.serializer(NothingSerializer()).descriptor.serialName to "add items",
        Modification.ListRemove.serializer(NothingSerializer()).descriptor.serialName to "remove where",
        Modification.ListRemoveInstances.serializer(NothingSerializer()).descriptor.serialName to "remove items",
        "ListPerElement" to "for each",
        Modification.SetAppend.serializer(NothingSerializer()).descriptor.serialName to "add items",
        Modification.SetRemove.serializer(NothingSerializer()).descriptor.serialName to "remove where",
        Modification.SetRemoveInstances.serializer(NothingSerializer()).descriptor.serialName to "remove items",
        "SetPerElement" to "for each",
    )

    private val MySealedClassSerializer.Option<Modification<Any?>, *>.words: String
        get() = wording[serializer.descriptor.serialName] ?: serializer.displayName

    @Suppress("UNCHECKED_CAST")
    private fun partContext(context: RenderContext<Modification<Any?>>, part: KSerializer<*>): RenderContext<Modification<Any?>> = RenderContext(
        part as KSerializer<Modification<Any?>>, context.fieldAnnotations, place = context.place,
        enclosing = context.enclosing + Enclosure(context.place, id), route = context.route,
    )

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Modification<Any?>>, value: Reactive<Modification<Any?>>) {
        val options = (context.serializer as ModificationSerializer<Any?>).options
        val shown = remember { options.find { o -> o.isInstance(value()) } ?: options.first() }
        row {
            gap = 0.25.rem
            centered.text { ::content { shown().words } }
            expanding.swapView {
                swapping(current = { shown() }) { option ->
                    val sub = partContext(context, option.serializer)
                    module.view(sub, value.lens { if (option.isInstance(it)) it else sub.serializer.default() })(centeredVertically)
                }
            }
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Modification<Any?>>, value: MutableValidated<Modification<Any?>>) {
        val options = (context.serializer as ModificationSerializer<Any?>).options
        val type = value.lens(
            get = { options.find { o -> o.isInstance(it) } ?: options.first() },
            set = { it.serializer.default() },
        )
        val shown = remember { type() }
        row {
            centered.sizeConstraints(width = options.maxOf { it.words.length.times(0.65).rem }).card.select {
                bind(type, Constant(options)) { it.words }
            }
            expanding.swapView {
                swapping(current = { shown() }) { option ->
                    val sub = partContext(context, option.serializer)
                    module.form(sub, (value.lens(get = { if (option.isInstance(it)) it else sub.serializer.default() }, set = { it }) as MutableReactive<Modification<Any?>>).validated())(centeredVertically)
                }
            }
        }
    }
}

internal fun FormModule.registerModification() {
    @Suppress("UNCHECKED_CAST")
    val modification = exactly(Modification.serializer(NothingSerializer())) as TypeMatch<Modification<Any?>>
    register(modification, Place.Line, ModificationFillIn)
    register(modification, ModificationFillIn)
}
