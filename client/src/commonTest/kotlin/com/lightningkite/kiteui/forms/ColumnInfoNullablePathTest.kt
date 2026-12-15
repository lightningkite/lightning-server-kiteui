@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.optics.*
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.database.optics.AnyOpticSerializer
import com.lightningkite.services.database.HasId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.lightningkite.lightningserver.db.runTest2
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Queryable
data class NullablePathAction(
    val at: Instant,
    val reason: String = "",
)

@Queryable
data class NullablePathModel(
    override val _id: Uuid = Uuid.random(),
    val voided: NullablePathAction? = null,
    val createdAt: Instant,
) : HasId<Uuid>

/**
 * `voided.at` reads as null whenever `voided` is null, even though `at` itself is not nullable.
 * The column has to be rendered by a renderer that accepts null, or it crashes on every row that
 * has not been voided.
 */
class ColumnInfoNullablePathTest {
    private val module = FormModule().apply { defaults() }
    private val paths = AnyOpticSerializer(NullablePathModel.serializer())

    @Test
    fun pathThroughNullableIsNullable() {
        assertTrue(paths.fromString("voided.at").readSerializer.descriptor.isNullable)
    }

    @Test
    fun directPathKeepsItsOwnNullability() {
        assertTrue(!paths.fromString("createdAt").readSerializer.descriptor.isNullable)
        assertTrue(paths.fromString("voided").readSerializer.descriptor.isNullable)
    }

    @Test
    fun columnThroughNullableUsesNullTolerantRenderer() = runTest2 {
        // The module draws a null itself when the column's type says it may be one, so a cell never hands it on.
        val column = ColumnInfo(paths.fromString("voided.at"))
        assertTrue(column.ctx.serializer.descriptor.isNullable)
        assertEquals(listOf(""), module.exportTexts(column.ctx, listOf(null), column.viewRenderer(module)))
    }

    @Test
    fun directColumnStillUsesPlainRenderer() {
        val column = ColumnInfo(paths.fromString("createdAt"))
        assertTrue(!column.ctx.serializer.descriptor.isNullable)
        assertEquals(InstantTextViewRenderer.id, module.viewRenderer(column.ctx.copy(place = Place.Line))?.id)
    }
}
