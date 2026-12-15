@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ConditionSerializer
import com.lightningkite.services.database.listElement
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.SortPartSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.NothingSerializer
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind

/**
 * Registers the library's renderers, at priorities within 0 to 2.
 *
 * ```kotlin
 * val module = FormModule().apply { defaults() }
 * ```
 */
public fun FormModule.defaults() {
    registerPrimitives()
    registerDateTimes()
    registerDateRanges()
    registerSpecialTypes()
    registerServerFile()
    registerSortPath()
    registerModification()
    registerForeignKey()
    registerEnum()
    registerWrapper()
    registerMySealed()
    registerVirtualSealed()
    registerNormalSealed()
    registerSingletonObject()
    registerMap()
    registerRecords()
    registerJson()
    registerHex()
    registerCsv()

    // A value that may be absent is edited behind a checkbox, or, if it is a record the module knows has no editor of
    // its own, as a section to add or remove.
    register(RendererMatch(requireNullable = true, priority = 0.4), OptionalValueEditRenderer)
    register(
        RendererMatch(
            requireNullable = true,
            requireOther = { context, module ->
                val inner = context.serializer.nullElement()
                inner != null && !inner.descriptor.isInline && !inner.fields.isNullOrEmpty() && !module.hasOwnEditor(context.notNull())
            },
            priority = 0.5,
        ),
        OptionalSectionEditRenderer,
    )

    // A list or a set: counted in a line, a table if it holds records (which their serializer's fields tell).
    register(RendererMatch(requireKinds = setOf(StructureKind.LIST), requireNullable = false, priority = 0.8), Place.Line, ItemCountViewRenderer)
    val records = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.LIST),
        requireNullable = false,
        requireOther = { context, _ -> context.serializer.listElement()?.fields != null },
        priority = 0.9,
    )
    register(records, Place.Block, TableViewRenderer)
    register(records, Place.Section, TableViewRenderer)
    // A list, not a set (that is edited as a set): its cards, with chips offered beside them.
    val list = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.LIST),
        requireNullable = false,
        requireOther = { context, _ -> !context.serializer.descriptor.isSet },
        priority = 0.8,
    )
    register(list, Place.Block, ListCardsRenderer)
    register(list, Place.Section, ListCardsRenderer)
    register(list, ListCardsRenderer)
    register(list.copy(priority = 0.5), Place.Block, HorizontalChipsRenderer)
    register(list.copy(priority = 0.5), HorizontalChipsRenderer)
    // The admin's sort menu, as chips.
    val sortParts = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.LIST),
        requireNullable = false,
        requireOther = { context, _ ->
            context.serializer.descriptor.getElementDescriptor(0).serialNameFQN() == SortPartSerializer(NothingSerializer()).descriptor.serialNameFQN()
        },
        priority = 1.2,
    )
    register(sortParts, Place.Block, HorizontalChipsRenderer)
    register(sortParts, HorizontalChipsRenderer)
    val set = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.LIST),
        requireNullable = false,
        requireOther = { context, _ -> context.serializer.descriptor.isSet },
        priority = 0.85,
    )
    register(set, Place.Block, SetCardsRenderer)
    register(set, SetCardsRenderer)
    val enumSet = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.LIST),
        requireNullable = false,
        requireOther = { context, _ ->
            context.serializer.descriptor.isSet && context.serializer.descriptor.getElementDescriptor(0).kind == SerialKind.ENUM
        },
        priority = 0.95,
    )
    register(enumSet, Place.Line, EnumCheckboxesRenderer)
    register(enumSet, Place.Block, EnumCheckboxesRenderer)
    register(enumSet, EnumCheckboxesRenderer)

    // A condition reads as a sentence, with fill in the blank offered beside it in a block; it is edited by the simple
    // filter where that applies (conditions on records), and otherwise by fill in the blank.  Both read the parts from
    // the serializer itself, which the serial name doesn't promise.
    @Suppress("UNCHECKED_CAST")
    val condition = RendererMatch.type(Condition.serializer(NothingSerializer())) as RendererMatch<Condition<Any?>>
    register(condition.copy(priority = 1.5), Place.Line, ConditionSentenceViewRenderer)
    register(condition.copy(priority = 1.5), Place.Block, ConditionSentenceViewRenderer)
    val conditionSerializer = condition.copy(requireOther = { context, _ -> context.serializer is ConditionSerializer<*> })
    register(conditionSerializer, Place.Block, ConditionFillInRenderer)
    register(conditionSerializer, ConditionFillInRenderer)
    val conditionOnRecord = condition.copy(
        requireOther = { context, _ ->
            val type = (context.serializer as? ConditionSerializer<*>)?.inner
            type != null && type.fields != null && !type.descriptor.isInline
        },
        priority = 2.0,
    )
    register(conditionOnRecord, SimpleFilterEditRenderer)
}
