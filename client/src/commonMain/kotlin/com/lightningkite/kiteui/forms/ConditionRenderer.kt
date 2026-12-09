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
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ConditionSerializer
import com.lightningkite.services.database.MySealedClassSerializer
import com.lightningkite.services.database.default
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.NothingSerializer

/** A condition as a sentence, such as "name contains ann and bib >= 5". */
internal object ConditionSentence : ViewRenderer<Condition<Any?>> {
    override val id = RendererId("sentence")
    override val name = "Sentence"
    override val intent = "Reads the condition as a sentence."
    override fun width(context: RenderContext<Condition<Any?>>, module: FormModule): Dimension = 20.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Condition<Any?>>, value: Reactive<Condition<Any?>>) {
        text { ::content { value().friendly() } }
    }
}

/** A condition built by picking each part's kind ("is", "and", "contains"), then filling in what that kind needs. */
internal object ConditionFillIn : ViewRenderer<Condition<Any?>>, EditRenderer<Condition<Any?>> {
    override val id = RendererId("fill-in-the-blank")
    override val name = "Fill in the blank"
    override val intent = "Builds any condition, nested ones included, a part at a time."
    override fun width(context: RenderContext<Condition<Any?>>, module: FormModule): Dimension = 20.rem
    override fun fits(context: RenderContext<Condition<Any?>>, module: FormModule): Boolean = context.serializer is ConditionSerializer<*>

    private val wording: Map<String, String> = mapOf(
        Condition.Never.serializer().descriptor.serialName to "nothing",
        Condition.Always.serializer().descriptor.serialName to "everything",
        Condition.And.serializer(NothingSerializer()).descriptor.serialName to "and",
        Condition.Or.serializer(NothingSerializer()).descriptor.serialName to "or",
        Condition.Not.serializer(NothingSerializer()).descriptor.serialName to "not",
        Condition.Equal.serializer(NothingSerializer()).descriptor.serialName to "is",
        Condition.NotEqual.serializer(NothingSerializer()).descriptor.serialName to "isn't",
        Condition.Inside.serializer(NothingSerializer()).descriptor.serialName to "is one of",
        Condition.NotInside.serializer(NothingSerializer()).descriptor.serialName to "isn't one of",
        Condition.IfNotNull.serializer(NothingSerializer()).descriptor.serialName to "is present and",
        Condition.GreaterThan.serializer(NothingSerializer()).descriptor.serialName to ">",
        Condition.LessThan.serializer(NothingSerializer()).descriptor.serialName to "<",
        Condition.GreaterThanOrEqual.serializer(NothingSerializer()).descriptor.serialName to ">=",
        Condition.LessThanOrEqual.serializer(NothingSerializer()).descriptor.serialName to "<=",
        Condition.CollectionAllElements.serializer(NothingSerializer(), NothingSerializer()).descriptor.serialName to "entries all",
        Condition.CollectionAnyElements.serializer(NothingSerializer(), NothingSerializer()).descriptor.serialName to "any entry",
        Condition.IntBitsClear.serializer().descriptor.serialName to "has these bits cleared",
        Condition.IntBitsSet.serializer().descriptor.serialName to "has these bits set",
        Condition.IntBitsAnyClear.serializer().descriptor.serialName to "has any of these bits cleared",
        Condition.IntBitsAnySet.serializer().descriptor.serialName to "has any of these bits set",
        Condition.GeoDistance.serializer().descriptor.serialName to "distance is",
        Condition.StringContains.serializer().descriptor.serialName to "contains",
        Condition.RegexMatches.serializer().descriptor.serialName to "matches regex",
    )

    private val MySealedClassSerializer.Option<Condition<Any?>, *>.words: String
        get() = wording[serializer.descriptor.serialName] ?: serializer.displayName

    @Suppress("UNCHECKED_CAST")
    private fun partContext(context: RenderContext<Condition<Any?>>, part: KSerializer<*>): RenderContext<Condition<Any?>> = RenderContext(
        part as KSerializer<Condition<Any?>>, context.fieldAnnotations, place = context.place,
        enclosing = context.enclosing + Enclosure(context.place, id), route = context.route,
    )

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Condition<Any?>>, value: Reactive<Condition<Any?>>) {
        val options = (context.serializer as ConditionSerializer<Any?>).options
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
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Condition<Any?>>, value: MutableValidated<Condition<Any?>>) {
        val options = (context.serializer as ConditionSerializer<Any?>).options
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
                    module.form(sub, (value.lens(get = { if (option.isInstance(it)) it else sub.serializer.default() }, set = { it }) as MutableReactive<Condition<Any?>>).validated())(centeredVertically)
                }
            }
        }
    }
}

// The simple editor fits only conditions on records; fill-in-the-blank stays offered beside it, and is the editor for
// any other condition.  Registered after it, so among equals it comes first.
internal fun FormModule.registerCondition() {
    @Suppress("UNCHECKED_CAST")
    val condition = exactly(Condition.serializer(NothingSerializer())) as TypeMatch<Condition<Any?>>
    register(condition, Place.Line, ConditionSentence)
    register(condition, Place.Block, ConditionFillIn)
    register(condition, Place.Block, ConditionSentence)
    register(condition, ConditionFillIn)
    register(condition, SimpleFilter)
}
