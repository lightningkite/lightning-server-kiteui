@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.optics.*
import com.lightningkite.services.data.AdminTableColumns
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.database.HasId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import com.lightningkite.lightningserver.db.runTest2
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Queryable
data class VoidAction(
    val at: Instant,
    val by: String = "",
)

@Queryable
@AdminTableColumns(["amount", "voided.at"])
data class VoidablePayment(
    override val _id: Uuid = Uuid.random(),
    val amount: Int = 0,
    val voided: VoidAction? = null,
) : HasId<Uuid>

/**
 * The shape that broke the admin tables: a column path whose intermediate is nullable and whose
 * leaf is not. `voided.at` reads as null on every un-voided row, so the column has to be rendered
 * by a renderer that takes a null - the leaf's own `Instant` serializer says no null can come, so a renderer for
 * `Instant` is handed the null, calls `Instant.toLocalDateTime` on it and takes the whole table body down with it.
 */
class AdminTableColumnNullIntermediateTest {
    private val module = FormModule().apply { defaults() }
    private val column = VoidablePayment.serializer().defaultColumns().first { it.toString().endsWith("at") }

    @Test
    fun adminTableColumnsResolvesTheNestedPath() {
        assertEquals(
            listOf("amount", "voided?.at"),
            VoidablePayment.serializer().defaultColumns().map { it.toString() }
        )
    }

    @Test
    fun nullIntermediateMakesTheColumnReadNull() {
        assertNull(column.get(VoidablePayment(amount = 100, voided = null)))
    }

    @Test
    fun theColumnIsRenderedByANullTolerantRenderer() = runTest2 {
        val info = ColumnInfo(column)
        assertTrue(info.ctx.serializer.descriptor.isNullable)
        assertEquals(listOf(""), module.exportTexts(info.ctx, listOf(null), info.viewRenderer(module)))
    }

    /**
     * Guards the actual fix: picking the renderer off the leaf property's own serializer - what
     * [ColumnInfo] did before [readSerializer] existed - lands on the renderer that cannot take a
     * null. If this ever stops being true the test above stops proving anything.
     */
    @Test
    fun theLeafSerializerAloneWouldPickTheCrashingRenderer() {
        assertFalse(column.coerceToOptic().serializer.descriptor.isNullable)
    }
}
