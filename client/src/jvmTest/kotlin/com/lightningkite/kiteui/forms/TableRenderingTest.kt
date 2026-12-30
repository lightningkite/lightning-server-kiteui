@file:OptIn(ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.ExperimentalKiteUi
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.testing.UiTestScope
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.kiteui.views.direct.sizeConstraints
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.kiteui.views.l2.TableColumn
import com.lightningkite.kiteui.views.l2.table
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.Mask
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.eq
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [renderTable]'s rows are windowed, and the JVM's windowed list lays out nothing, so these tests see its header and
 * empty state only.  Cells are checked through [tableColumn] in a plain table; rows, links and paging are checked in
 * the browser.
 */
class TableRenderingTest {
    private val module = FormModule().apply { defaults() }
    private val racers = listOf(FieldsTestRacer(bib = 7, name = "Ann", club = "Striders"), FieldsTestRacer(bib = 9, name = "Bob", club = "Pacers"))
    private val columns = Signal(listOf(FieldsTestRacer.name, FieldsTestRacer.club).map { ColumnInfo(it) })

    private fun ElementWriter.table(
        items: List<FieldsTestRacer>,
        extraColumns: List<TableColumn<FieldsTestRacer>> = emptyList(),
    ) = col {
        debugName = "page"
        sizeConstraints(height = 30.rem).renderTable(
            module = module,
            innerSerializer = FieldsTestRacer.serializer(),
            items = Constant(Constant(items)),
            columns = columns,
            extraColumns = extraColumns,
        )
    }

    private suspend fun UiTestScope.buttons(): List<String> =
        snapshot("page").lines().filter { it.contains(": Button [click]") }.map { it.trim().substringBefore(":") }

    @Test
    fun headersShowColumnNamesWithTheirControls() = uiTest(content = { table(racers) }) {
        val snapshot = snapshot("page")
        assertTrue(snapshot.indexOf("\"Name\"") in 0 until snapshot.indexOf("\"Club\""), snapshot)
        // Removing is in the column menus, so the only button is the add-column one.
        assertEquals(columns.value.size, findClickable("MenuButton").size, snapshot)
        assertEquals(1, buttons().size, snapshot)
        assertFalse(snapshot.contains("No items"), snapshot)
    }

    @Test
    fun cellsShowEachRowsValues() = uiTest(content = {
        col {
            debugName = "page"
            table(Constant(racers), Constant(columns.value.map { it.tableColumn(module) }))
        }
    }) {
        for (cell in listOf("Ann", "Striders", "Bob", "Pacers")) assertTextVisible(cell, "page")
    }

    @Test
    fun aStatusColumnShowsItsChip() = uiTest(content = {
        col {
            debugName = "page"
            table(
                Constant(listOf(StatusTestRecord(stage = StatusTestStage.InReview, featured = true), StatusTestRecord(featured = false))),
                Constant(listOf(StatusTestRecord.stage, StatusTestRecord.featured).map { ColumnInfo(it).tableColumn(module) }),
            )
        }
    }) {
        val snapshot = snapshot("page")
        assertTextVisible("In Review", "page")
        assertTextVisible("Draft", "page")
        assertEquals(1, Regex("\"Featured\"").findAll(snapshot).count() - 1, "the header, and a chip only where it's true:\n$snapshot")
        assertFalse(snapshot.contains("false") || snapshot.contains("true"), snapshot)
    }

    @Test
    fun removingAColumn() = uiTest(content = { table(racers) }) {
        click(findClickable("MenuButton")[1].path)
        click(findClickable("Remove column").first().path)
        waitFor(description = "the club column to be removed") { columns.value.map { it.path } == listOf(FieldsTestRacer.name) }
        waitFor(description = "the club header to disappear") { !snapshot("page").contains("\"Club\"") }
        assertTextVisible("Name", "page")
    }

    @Test
    fun removingAColumnOfAPlainTable() = uiTest(content = {
        col {
            debugName = "page"
            table(Constant(racers), module.editableColumns(FieldsTestRacer.serializer(), columns))
        }
    }) {
        assertTextVisible("Striders", "page")
        click(findClickable("MenuButton")[1].path)
        click(findClickable("Remove column").first().path)
        waitFor(description = "the club cells to disappear") { !snapshot("page").contains("Striders") }
        assertEquals(listOf(FieldsTestRacer.name), columns.value.map { it.path })
        assertTextVisible("Ann", "page")
    }

    @Test
    fun extraColumnsComeAfterTheDataColumns() = uiTest(content = {
        table(racers, extraColumns = listOf(TableColumn.custom({ "Next bib" }, 6.rem) { row -> text { ::content { "${row().bib + 1}" } } }))
    }) {
        val snapshot = snapshot("page")
        assertTrue(snapshot.indexOf("\"Club\"") in 0 until snapshot.indexOf("\"Next bib\""), snapshot)
    }

    @Test
    fun emptyListShowsTheEmptyState() = uiTest(content = { table(emptyList()) }) {
        assertTextVisible("No items", "page")
        assertTextVisible("Name", "page")
    }

    @Test
    fun aCellTheRowsPermissionsHideIsEmpty() = uiTest(content = {
        // Club is masked unless the bib is 7, so Ann's shows and Bob's doesn't.
        val masked = FormModule().apply {
            defaults()
            types = listOf(
                TypeInfo(
                    FieldsTestRacer.serializer(),
                    cache = { error("cache not exercised") },
                    page = { null },
                    renderToString = { "" },
                    permissions = {
                        ModelPermissions.allowAll<FieldsTestRacer>().copy(
                            readMask = Mask(listOf(Condition<FieldsTestRacer> { it.bib eq 7 } to Modification<FieldsTestRacer> { it.club assign "" }))
                        )
                    },
                ),
            )
        }
        col {
            debugName = "page"
            table(Constant(racers), Constant(columns.value.map { it.tableColumn(masked) }))
        }
    }) {
        waitFor(description = "Bob's club to be hidden") { !snapshot("page").contains("Pacers") }
        for (cell in listOf("Ann", "Striders", "Bob")) assertTextVisible(cell, "page")
    }

    @Test
    fun numberCellsAreFormattedAsTheirEditorIs() = uiTest(content = {
        col {
            debugName = "page"
            table(Constant(listOf(FieldsTestRacer(bib = 1234))), Constant(listOf(ColumnInfo(FieldsTestRacer.bib).tableColumn(module))))
        }
    }) {
        assertTextVisible("1,234", "page")
    }
}
