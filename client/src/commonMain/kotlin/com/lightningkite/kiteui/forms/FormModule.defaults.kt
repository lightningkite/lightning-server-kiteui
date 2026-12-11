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
 * Registers the library's renderers.
 *
 * ```kotlin
 * val module = FormModule().apply { defaults() }
 * ```
 */
public fun FormModule.defaults() {
    registeringLibrary = true

    // Each of these registers renderers that nothing else in the library matches as closely, so their order doesn't
    // matter.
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

    // Where two of the library's renderers match a type equally, the later one wins (the selection rule), so the
    // order below is policy.  Each such pair is here, and nowhere else.

    // A nullable value is edited behind a checkbox, unless a later editor at the same level takes it: a nullable
    // record's Add / Remove section, or a nullable enum's dropdown or buttons, which offer "N/A" or "None" themselves.
    val nullable = TypeMatch.shape("nullable") { it.isNullable }
    register(nullable, OptionalValue)
    register(nullable, OptionalSection)
    val nullableEnum = TypeMatch.shape("nullable enum") { it.isNullable && it.kind == SerialKind.ENUM }
    register(nullableEnum, Dropdown)
    // An enum of a few short options is a row of buttons where it fits, with the dropdown offered beside it.
    register(TypeMatch.kind(SerialKind.ENUM), Segmented)
    register(nullableEnum, Segmented)

    // A list: side by side before one under another, so the list is the default and the chips are offered beside it;
    // the table after both, so a list of records (the only list it fits) is a table.
    val list = TypeMatch.kind(StructureKind.LIST)
    register(list, Place.Line, ItemCount)
    register(list, Place.Block, HorizontalChips)
    register(list, HorizontalChips)
    register(list, Place.Block, ListCards)
    register(list, Place.Section, ListCards)
    register(list, ListCards)
    register(list, Place.Block, Table)
    register(list, Place.Section, Table)
    val sortParts = TypeMatch.shape("sort parts") {
        it.kind == StructureKind.LIST && it.getElementDescriptor(0).serialNameFQN() == SortPartSerializer(NothingSerializer()).descriptor.serialNameFQN()
    }
    register(sortParts, Place.Block, HorizontalChips)
    register(sortParts, HorizontalChips)

    // A set: its cards, then the table, so a set of records is a table; then the checkboxes, which fit only a set of
    // enum values and win there.
    val set = TypeMatch.shape("set") { it.isSet }
    register(set, Place.Block, SetCards)
    register(set, SetCards)
    register(set, Place.Block, Table)
    val enumSet = TypeMatch.shape("enum set") { it.isSet && it.getElementDescriptor(0).kind == SerialKind.ENUM }
    register(enumSet, Place.Line, EnumCheckboxes)
    register(enumSet, Place.Block, EnumCheckboxes)
    register(enumSet, EnumCheckboxes)

    // A condition reads as a sentence in a block, with fill in the blank offered beside it; it is edited by the simple
    // filter where that fits (conditions on records), and otherwise by fill in the blank.
    @Suppress("UNCHECKED_CAST")
    val condition = TypeMatch.exactly(Condition.serializer(NothingSerializer())) as TypeMatch<Condition<Any?>>
    register(condition, Place.Line, ConditionSentence)
    register(condition, Place.Block, ConditionFillIn)
    register(condition, Place.Block, ConditionSentence)
    register(condition, ConditionFillIn)
    register(condition, SimpleFilter)

    registeringLibrary = false
}
