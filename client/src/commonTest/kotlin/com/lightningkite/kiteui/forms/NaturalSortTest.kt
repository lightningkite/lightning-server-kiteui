package com.lightningkite.kiteui.forms

import kotlin.test.Test
import kotlin.test.assertEquals

class NaturalSortTest {
    @Test
    fun aRecordWithATimestampSortsNewestFirst() {
        assertEquals(
            listOf("createdAt" to false),
            NullablePathModel.serializer().naturalSort().map { it.field.toString() to it.ascending },
        )
    }
}
