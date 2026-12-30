@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.ExperimentalKiteUi
import com.lightningkite.kiteui.models.*
import com.lightningkite.kiteui.models.DropTargetDelegate
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.l2.TableColumn
import com.lightningkite.kiteui.views.l2.TableRowContainer
import com.lightningkite.kiteui.views.l2.tableWindowed
import com.lightningkite.kiteui.reactive.AppState
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.*
import com.lightningkite.optics.lens
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.views.l2.dialog
import com.lightningkite.lightningserver.admin.walkDataClassPathsLimitedRecursion
import com.lightningkite.lightningserver.db.LimitReactiveList
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.extensions.contains
import com.lightningkite.reactive.extensions.withWrite
import com.lightningkite.services.database.*
import com.lightningkite.kotlinx.serialization.csv.appendCsvRows
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.StructureKind

/** A list of records as a table, a column per field.  Public so an app drawing its own table can tell it is chosen. */
public object TableViewRenderer : ViewRenderer<Any?> {
    override val id: RendererId = RendererId("table")
    override val name: String = "Table"
    override val intent: String = "Shows the records as rows of a table, a column per field."
    override val drawsLabel: Boolean = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    @Suppress("UNCHECKED_CAST")
    @OptIn(ExperimentalKiteUi::class)
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val innerSerializer = context.serializer.listElement() as KSerializer<Any?>
        col {
            sectionHeading(context)
            frame {
                sizeConstraints(height = 30.rem).renderTable(
                    module = module,
                    innerSerializer = innerSerializer,
                    items = Constant(value.lens { (it as Collection<Any?>).toList() }),
                    columns = Signal(innerSerializer.defaultColumns().map { ColumnInfo(it) }),
                    linkTo = null,
                    action = null,
                    enclosing = context.enclosing,
                )
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> =
        context.exportElements(values as List<Collection<Any?>>, module)
}

/**
 * The serializer for what reading this path actually yields.
 *
 * [Optic.get] returns null as soon as any step along the way is null, so a path that
 * reaches through a nullable property yields a nullable value even when its own last property
 * is not nullable - `voided.at` on a `voided: RecordedAction?` being the typical case. Renderers
 * are picked from this serializer, so it has to say so or a non-null renderer gets handed a null.
 */
public val AnyOptic<*>.readSerializer: KSerializer<Any?>
    get() {
        @Suppress("UNCHECKED_CAST")
        val leaf = coerceToOptic().serializer as KSerializer<Any?>
        if (leaf.descriptor.isNullable) return leaf
        if (fields.dropLast(1).none { it.serializer.descriptor.isNullable }) return leaf
        @Suppress("UNCHECKED_CAST")
        return (leaf as KSerializer<Any>).nullable as KSerializer<Any?>
    }

/** A table column: the field at [path], drawn in a line by [rendererSelected] if it is offered there, else by the module's choice. */
@ExperimentalKiteUi
@Serializable
public data class ColumnInfo<T>(
    val path: AnyOptic<T>,
    val rendererSelected: RendererId? = null
) {
    /**
     * The column's context, for choosing its renderer.  It is located at [path] of no row in particular, which is all
     * choosing reads; each cell is located in its own row.
     */
    @Suppress("UNCHECKED_CAST")
    @Transient val ctx: RenderContext<Any?> =
        RenderContext(path.readSerializer, path.leafAnnotations(), FieldLocation(Constant(null) as Reactive<T>, path.coerceToOptic()), Place.Line)

    internal fun viewRenderer(module: FormModule, column: RenderContext<Any?> = ctx): ViewRenderer<Any?> {
        val line = column.notNull()
        return module.options(line).firstOrNull { it.id == rendererSelected } ?: module.viewRenderer(line)
    }
}

/** What the table's header and an export's header row call this column. */
@ExperimentalKiteUi
internal val ColumnInfo<*>.header: String get() = path.fields.joinToString(" ") { it.displayName }

/**
 * CSV of [items] with one column per entry of [columns], each cell from that column's chosen renderer.  A cell a
 * spreadsheet would run as a formula (starting with `=`, `+`, `-`, `@`, a tab or a carriage return) is written with a
 * leading `'` to stay text, except in a column of numbers, whose minus signs are their own.
 */
@Suppress("UNCHECKED_CAST")
@ExperimentalKiteUi
public suspend fun <T> FormModule.exportCsv(items: List<T>, columns: List<ColumnInfo<T>>): String {
    val cellsByColumn = columns.map { column ->
        // Where the row's permissions hide the field, the server sent a placeholder: it never reaches the renderer, and
        // the cell is empty, as the table shows it.
        val shown = items.map { loadedVisibility(it, column.path) != FieldVisibility.HIDDEN }
        val shownValues = items.filterIndexed { row, _ -> shown[row] }.map { (column.path as Optic<T, Any?>).get(it) }
        val texts = exportTexts(column.ctx, shownValues, column.viewRenderer(this)).iterator()
        val isNumber = (column.ctx.serializer.nullElement() ?: column.ctx.serializer).descriptor.kind in numberKinds
        shown.map { isShown ->
            if (!isShown) ""
            else texts.next().let { text -> if (!isNumber && text.firstOrNull() in formulaStarts) "'$text" else text }
        }
    }
    val rows = items.indices.map { row -> cellsByColumn.map { it[row] } }
    return buildString { appendCsvRows(sequenceOf(columns.map { it.header }) + rows.asSequence()) }
}

private val formulaStarts = setOf('=', '+', '-', '@', '\t', '\r')

/** The last field's annotations, marking a typed `_id` that names its own type as the record's key rather than a reference. */
private fun AnyOptic<*>.leafAnnotations(): List<SerializableAnnotation> {
    val leaf = fields.lastOrNull() ?: return listOf()
    val owner = coerceToOptic().ownerSerialName() ?: return leaf.serializableAnnotations
    return leaf.serializableAnnotationsWithPkAnnotationIfId(owner)
}

/**
 * A table column showing [ColumnInfo.path] in a line by its renderer, as wide as that renderer asks; a `@Status` field
 * shows as its status chip instead.
 * A cell is empty where the row's permissions hide the field, as the server sends a placeholder there.  [enclosing] is
 * what the table is drawn inside, when a renderer draws it.
 */
@Suppress("UNCHECKED_CAST")
@ExperimentalKiteUi
public fun <T> ColumnInfo<T>.tableColumn(module: FormModule, enclosing: List<Enclosure> = emptyList()): TableColumn<T> {
    val status = path.fields.lastOrNull()?.takeIf { it.isStatus }?.statusWording()
    val column = ctx.copy(enclosing = enclosing)
    val viewer = viewRenderer(module, column)
    val drawnAt = module.drawnAt(column)
    return TableColumn(
        name = { header },
        sizing = TableColumn.Sizing.Fixed(viewer.width(column.notNull(), module) ?: 12.rem),
        render = { row ->
            val visibility = module.savedVisibility(row, path)
            val value = row.lens(path as Optic<Any?, Any?>)
            val cell = column.copy(location = FieldLocation(row, path.coerceToOptic()))
            frame {
                ::shown { visibility() != FieldVisibility.HIDDEN }
                if (status != null) atStart.card.text {
                    ::shown { status(value()) != null }
                    ::content { status(value()) ?: "" }
                }
                else module.view(cell, value, viewer, drawnAt)()
            }
        },
    )
}

private val STACKED_BELOW = 40.rem

/**
 * The table columns for [columns], whose headers let the viewer change it: reorder by dragging, remove, add from the
 * fields of [innerSerializer] (a data class), and, with [FormModule.offerDeveloperRenderers], draw by another renderer.
 * For a table stacking below the usual 40rem; stacked, a row is headed by its title.
 *
 * @param extraColumns Computed columns, shown after [columns] and not editable by the viewer.
 * @param enclosing What the table is drawn inside, when a renderer draws it, so its cells are drawn inside that too.
 */
@Suppress("UNCHECKED_CAST")
@ExperimentalKiteUi
public fun <T> FormModule.editableColumns(
    innerSerializer: KSerializer<T>,
    columns: MutableReactive<List<ColumnInfo<T>>>,
    extraColumns: List<TableColumn<T>> = emptyList(),
    enclosing: List<Enclosure> = emptyList(),
): Reactive<List<TableColumn<T>>> {
    fun ElementWriter.CanAddTheme.headerControls(col: ColumnInfo<T>, name: ReactiveContext.() -> String) = row {
        val mimeType = "x-lskui/column"
        val colSer = ColumnInfo.serializer(innerSerializer)
        dragData = DragData(label = col.toString(), mimeType = mimeType, data = DefaultJson.encodeToString(colSer, col))
        dropTargetDelegate = object : DropTargetDelegate {
            override fun drop(event: DragEvent): Boolean {
                return event.data[mimeType]?.let { colStr ->
                    val otherCol = DefaultJson.decodeFromString(colSer, colStr)
                    launch {
                        columns set columns()
                            .let {
                                val t = it.toMutableList()
                                val myOldIndex = t.indexOf(col)
                                val otherOldIndex = t.indexOf(otherCol)
                                t.removeAt(otherOldIndex)
                                if (myOldIndex < otherOldIndex) t.add(t.indexOf(col), otherCol)
                                else t.add(t.indexOf(col) + 1, otherCol)
                                t
                            }
                    }
                    true
                } ?: false
            }
        }
        centered.expanding.text {
            ellipsis = true
            ::content { name() }
        }
        // Only the chevron: the column's name needs the room.
        centered.menuButton {
            requireClick = true
            centered.icon(Icon.chevronDown.resize(1.rem), "Column options")
            opensMenu {
                col {
                    val line = col.ctx.copy(enclosing = enclosing).notNull()
                    val options = options(line)
                    if (offersChoice(line, options)) {
                        val current = Constant(options.firstOrNull { it.id == col.rendererSelected } ?: options.first())
                        rendererChoices(options, current) { id ->
                            columns set columns().map { if (it == col) it.copy(rendererSelected = id) else it }
                        }
                    }
                    button {
                        row {
                            centered.icon(Icon.close.resize(1.rem), "Remove")
                            centered.text("Remove column")
                        }
                        onClick { columns set (columns() - col) }
                    }
                }
            }
        }
    }

    val addColumn = TableColumn<T>(name = { "" }, sizing = TableColumn.Sizing.Fixed(3.rem), header = {
        button {
            centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add Column")
            onClick {
                context.dialog { closer ->
                    col {
                        h3("Columns")
                        val search = Signal("")
                        fieldTheme.textInput {
                            hint = "Search fields"
                            content bind search
                        }
                        // A ceiling rather than a fixed height, so a short list doesn't leave a gap
                        // and a long one scrolls instead of running out of the dialog.
                        sizeConstraints(maxHeight = 30.rem, minWidth = 16.rem).scrolling.col {
                            (innerSerializer.fields as Array<Field<T, *>>)
                                .walkDataClassPathsLimitedRecursion(innerSerializer)
                                .forEach { path ->
                                    val name = path.fields.joinToString(" - ") { it.displayName }
                                    shownWhen { name.contains(search(), ignoreCase = true) }.toggleButton {
                                        text(name)
                                        checked bind columns.contains(ColumnInfo(path))
                                    }
                                }
                        }
                        button {
                            centered.text("Close")
                            onClick { closer() }
                        }
                    }
                }
            }
        }
    }, render = {})

    val titleFields = innerSerializer.defaultTitleFields().map { it.fields }
    val stacked = remember { AppState.windowInfo().width <= STACKED_BELOW }
    return remember {
        val (titles, others) = columns().partition { stacked() && it.path.fields in titleFields }
        // Stacked, a row is headed by its title, which needs no label.
        titles.map { col ->
            val plain = col.tableColumn(this@editableColumns, enclosing)
            TableColumn<T>(name = { "" }, sizing = plain.sizing, render = { row -> themed(H4Semantic).frame { plain.render(this, row) } })
        } + others.map { col ->
            val plain = col.tableColumn(this@editableColumns, enclosing)
            TableColumn(name = plain.name, sizing = plain.sizing, header = { headerControls(col, plain.name) }, render = plain.render)
        } + extraColumns + addColumn
    }
}

/**
 * A windowed table of [items], one column per entry of [columns], which the viewer can change; see [editableColumns].
 *
 * @param items The list to show.  When it is a [LimitReactiveList], its limit is raised as the viewer scrolls.
 * @param linkTo Makes each row a link.
 * @param action Makes each row a button, used when [linkTo] is null.
 * @param extraColumns Computed columns, shown after [columns] and not editable by the viewer.
 * @param rowTheme An extra theme for a row, such as [com.lightningkite.kiteui.models.SelectedSemantic] for the selected one.
 * @param enclosing What the table is drawn inside, when a renderer draws it, so its cells are drawn inside that too.
 */
@Suppress("UNCHECKED_CAST")
@ExperimentalKiteUi
public fun <T> ElementWriter.CanAddTheme.renderTable(
    module: FormModule,
    innerSerializer: KSerializer<T>,
    items: Reactive<Reactive<List<T>>>,
    columns: MutableReactive<List<ColumnInfo<T>>>,
    linkTo: ((T) -> () -> Page)? = null,
    action: (suspend (T) -> Unit)? = null,
    extraColumns: List<TableColumn<T>> = emptyList(),
    rowTheme: ReactiveContext.(T) -> ThemeDerivation = { ThemeDerivation.None },
    enclosing: List<Enclosure> = emptyList(),
) {
    if (innerSerializer.fields == null) {
        text("Not a data class")
        return
    }

    val tableColumns = module.editableColumns(innerSerializer, columns, extraColumns, enclosing)
    val rowContainer: TableRowContainer<T> = when {
        linkTo != null -> com.lightningkite.kiteui.views.l2.linkTo { linkTo(it)() }
        action != null -> { item -> button { onClick { action(item()) } } }
        else -> { _ -> this }
    }
    tableWindowed(
        data = remember { items()() },
        id = { (it as? HasId<*>)?._id ?: it },
        columns = tableColumns,
        rowTheme = rowTheme,
        stackedBelow = STACKED_BELOW,
        rowContainer = rowContainer,
        onLastVisible = { index ->
            val list = items.state.raw as? LimitReactiveList<T>
            if (list != null && list.limit < index + 50) list.limit = index + 100
        },
    )
}
