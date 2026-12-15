package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.DisplayName
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

@Serializable
enum class SegmentTestSix { One, Two, Three, Four, Five, Six }

@Serializable
enum class SegmentTestLong { Short, @DisplayName("Waiting on customer") WaitingOnCustomer }

class SegmentedSelectionTest {
    private val module = FormModule().apply { defaults() }
    private fun editor(serializer: KSerializer<*>) = module.editRenderer(RenderContext(serializer))

    @Test
    fun anEnumOfAFewShortOptionsIsButtonsWithTheDropdownOffered() {
        assertSame<Any?>(SegmentedEditRenderer, editor(StatusTestStage.serializer()))
        assertEquals(listOf<Any?>(SegmentedEditRenderer, DropdownEditRenderer), module.editOptions(RenderContext(StatusTestStage.serializer())).take(2))
    }

    @Test
    fun aNullableOneIsButtonsToo() {
        assertSame<Any?>(SegmentedEditRenderer, editor(StatusTestStage.serializer().nullable))
        assertEquals(listOf<Any?>(SegmentedEditRenderer, DropdownEditRenderer), module.editOptions(RenderContext(StatusTestStage.serializer().nullable)).take(2))
    }

    @Test
    fun moreThanFiveOptionsOrALabelOverTwelveCharactersIsADropdown() {
        assertSame<Any?>(DropdownEditRenderer, editor(SegmentTestSix.serializer()))
        assertSame<Any?>(DropdownEditRenderer, editor(SegmentTestLong.serializer()))
        assertSame<Any?>(DropdownEditRenderer, editor(SegmentTestLong.serializer().nullable))
    }
}
