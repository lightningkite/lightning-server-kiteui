@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.SortPartSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.NothingSerializer
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind

/**
 * Registers the library's renderers, whose priorities are within 0 to 2.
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

    // A value that may be absent is edited behind a checkbox, or, if it is a record, as a section to add or remove.
    val nullable = TypeMatch.shape("nullable") { it.isNullable }
    register(nullable, OptionalValue)
    register(nullable, OptionalSection)

    // A list or a set: counted in a line, a table if it holds records.
    val collection = TypeMatch.kind(StructureKind.LIST)
    register(collection, Place.Line, ItemCount)
    register(collection, Place.Block, Table)
    register(collection, Place.Section, Table)
    // A list, not a set (that is edited as a set): its cards, with chips offered beside them.
    val list = TypeMatch.shape("list") { it.kind == StructureKind.LIST && !it.isSet && !it.isNullable }
    register(list, Place.Block, ListCards)
    register(list, Place.Section, ListCards)
    register(list, ListCards)
    val offeredChips = HorizontalChips(0.5f)
    register(list, Place.Block, offeredChips)
    register(list, offeredChips)
    // The admin's sort menu.
    val sortParts = TypeMatch.shape("sort parts") {
        it.kind == StructureKind.LIST && !it.isNullable &&
            it.getElementDescriptor(0).serialNameFQN() == SortPartSerializer(NothingSerializer()).descriptor.serialNameFQN()
    }
    val sortChips = HorizontalChips(1.2f)
    register(sortParts, Place.Block, sortChips)
    register(sortParts, sortChips)
    val set = TypeMatch.shape("set") { it.isSet && !it.isNullable }
    register(set, Place.Block, SetCards)
    register(set, SetCards)
    val enumSet = TypeMatch.shape("enum set") { it.isSet && !it.isNullable && it.getElementDescriptor(0).kind == SerialKind.ENUM }
    register(enumSet, Place.Line, EnumCheckboxes)
    register(enumSet, Place.Block, EnumCheckboxes)
    register(enumSet, EnumCheckboxes)

    // A condition reads as a sentence, with fill in the blank offered beside it in a block; it is edited by the simple
    // filter where that applies (conditions on records), and otherwise by fill in the blank.
    @Suppress("UNCHECKED_CAST")
    val condition = TypeMatch.exactly(Condition.serializer(NothingSerializer())) as TypeMatch<Condition<Any?>>
    register(condition, Place.Line, ConditionSentence)
    register(condition, Place.Block, ConditionSentence)
    register(condition, Place.Block, ConditionFillIn)
    register(condition, ConditionFillIn)
    register(condition, SimpleFilter)
}
