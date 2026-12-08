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
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.*
import com.lightningkite.optics.lens
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.views.l2.dialog
import com.lightningkite.lightningserver.admin.walkDataClassPathsLimitedRecursion
import com.lightningkite.lightningserver.db.LimitReactiveList
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.extensions.contains
import com.lightningkite.reactive.extensions.withWrite
import com.lightningkite.services.database.*
import com.lightningkite.kotlinx.serialization.csv.appendCsvRows
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.StructureKind

/**
 * Renderer for List<T> as a table with columns.
 *
 * Only matches when inner element is a data class (has fields).
 * Primitive collections like List<String> will use the default ListRenderer.
 *
 * Features:
 * - Dynamic column selection
 * - Header row with column names
 * - RecyclerView for efficient rendering
 * - LimitReadable support for pagination
 * - Optional row click actions or navigation
 */
public object TableRenderer : Renderer<List<Any?>> {
    override val name: String = "Table"

    override fun priority(context: RenderContext<List<Any?>>, module: FormModule): Float {
        // Only match lists where inner type has fields
        if (context.serializer.descriptor.kind != StructureKind.LIST) return -1f

        val innerSerializer = context.serializer.listElement() ?: return -1f
        val properties = innerSerializer.fields ?: return -1f

        // Higher priority than ListRenderer (0.8f) for data classes - tables are better for structured data
        return 0.9f
    }

    @Suppress("UNCHECKED_CAST")
    override fun form(context: RenderContext<List<Any?>>, value: MutableReactive<List<Any?>>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit {
        // For now, table form just delegates to ListRenderer form
        // TODO: Implement editable table with inline editing
        return ListRenderer.form(context, value, module)
    }

    @Suppress("UNCHECKED_CAST")
    @OptIn(ExperimentalKiteUi::class)
    override fun view(context: RenderContext<List<Any?>>, value: Reactive<List<Any?>>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit {
        val innerSerializer = context.serializer.listElement() as KSerializer<Any?>
        return {
            frame {
                sizeConstraints(height = 30.rem).renderTable(
                    module = module,
                    innerSerializer = innerSerializer,
                    items = Constant(value),
                    columns = Signal(innerSerializer.defaultColumns().map { ColumnInfo(it, module) }),
                    linkTo = null,
                    action = null
                )
            }
        }
    }

    override fun cellView(context: RenderContext<List<Any?>>, value: Reactive<List<Any?>>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { "${value().size} items" } }
    }

    override fun columnWidth(context: RenderContext<List<Any?>>, module: FormModule): Double = 10.0

    override suspend fun exportText(context: RenderContext<List<Any?>>, value: List<Any?>, module: FormModule): String =
        context.exportElements(value, module)

    override fun labeledForm(
        context: RenderContext<List<Any?>>,
        value: MutableReactive<List<Any?>>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        col {
            row {
                h4(label)
                description?.let { desc ->
                    textPopover(desc).icon(Icon.info.copy(width = 1.rem, height = 1.rem), "Info")
                }
            }
            form(context, value, module)()
        }
    }

    override fun labeledView(
        context: RenderContext<List<Any?>>,
        value: Reactive<List<Any?>>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        col {
            row {
                h4(label)
                description?.let { desc ->
                    textPopover(desc).icon(Icon.info.copy(width = 1.rem, height = 1.rem), "Info")
                }
            }
            view(context, value, module)()
        }
    }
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

@Serializable
public data class ColumnInfo<T>(
    val path: AnyOptic<T>,
    val rendererSelected: String? = null
) {
    public constructor(path: AnyOptic<T>, renderer: Renderer<*>): this(path, renderer.name)
    public constructor(path: AnyOptic<T>, formModule: FormModule): this(path, formModule.select(RenderContext(path.readSerializer, path.leafAnnotations())))
    @Transient private var cached: Renderer<Any?>? = null
    @Transient val ctx: RenderContext<Any?> = RenderContext(path.readSerializer, path.leafAnnotations())
    public fun renderer(formModule: FormModule): Renderer<Any?> {
        return cached ?: run {
            val n = formModule.selectAll(ctx).find { it.name == rendererSelected }
                ?: formModule.select(ctx)
            cached = n
            n
        }
    }
    public fun columnWidth(formModule: FormModule): Double = renderer(formModule).columnWidth(ctx, formModule) ?: 8.0
}

/** What the table's header and an export's header row call this column. */
internal val ColumnInfo<*>.header: String get() = path.fields.joinToString(" ") { it.displayName }

/**
 * CSV of [items] with one column per entry of [columns], each cell from that column's chosen renderer.  A cell a
 * spreadsheet would run as a formula (starting with `=`, `+`, `-`, `@`, a tab or a carriage return) is written with a
 * leading `'` to stay text, except in a column of numbers, whose minus signs are their own.
 */
@Suppress("UNCHECKED_CAST")
public suspend fun <T> exportCsv(module: FormModule, items: List<T>, columns: List<ColumnInfo<T>>): String {
    // A column holds few distinct values (a club, a status), so each is worked out once and concurrently: a reference's
    // title is fetched once per ID, and the lookups can share a request.
    val textsByColumn = columns.map { HashMap<Any?, Deferred<String>>() }
    val rows = coroutineScope {
        items.map { item ->
            columns.mapIndexed { index, column ->
                // Empty where the row's permissions hide the field, as the table shows it; the server sent a placeholder.
                if (module.loadedVisibility(item, column.path) == FieldVisibility.HIDDEN) null
                else {
                    val value = (column.path as Optic<T, Any?>).get(item)
                    val isNumber = (column.ctx.serializer.nullElement() ?: column.ctx.serializer).descriptor.kind in numberKinds
                    textsByColumn[index].getOrPut(value) {
                        async {
                            val text = column.renderer(module).exportText(column.ctx, value, module)
                            if (!isNumber && text.firstOrNull() in formulaStarts) "'$text" else text
                        }
                    }
                }
            }
        }.map { row -> row.map { it?.await() ?: "" } }
    }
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
 * A table column showing [ColumnInfo.path] with its renderer's [Renderer.cellView], as wide as [ColumnInfo.columnWidth];
 * a `@Status` field shows as its status chip instead.
 * A cell is empty where the row's permissions hide the field, as the server sends a placeholder there.
 */
@Suppress("UNCHECKED_CAST")
@ExperimentalKiteUi
public fun <T> ColumnInfo<T>.tableColumn(module: FormModule): TableColumn<T> {
    val status = path.fields.lastOrNull()?.takeIf { it.isStatus }?.statusWording()
    return TableColumn(
        name = { header },
        sizing = TableColumn.Sizing.Fixed(columnWidth(module).rem),
        render = { row ->
            val visibility = module.savedVisibility(row, path)
            val value = row.lens(path as Optic<Any?, Any?>)
            frame {
                ::shown { visibility() != FieldVisibility.HIDDEN }
                if (status != null) atStart.card.text {
                    ::shown { status(value()) != null }
                    ::content { status(value()) ?: "" }
                }
                else renderer(module).cellView(ctx, value, module)()
            }
        },
    )
}

/**
 * A windowed table of [items], one column per entry of [columns], which the viewer can reorder by dragging headers,
 * remove, add to, and (with [FormModule.enableRendererSwitching]) re-render.
 *
 * @param items The list to show.  When it is a [LimitReactiveList], its limit is raised as the viewer scrolls.
 * @param linkTo Makes each row a link.
 * @param action Makes each row a button, used when [linkTo] is null.
 * @param extraColumns Computed columns, shown after [columns] and not editable by the viewer.
 * @param rowTheme An extra theme for a row, such as [com.lightningkite.kiteui.models.SelectedSemantic] for the selected one.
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
) {
    val properties = innerSerializer.fields as? Array<Field<T, Any?>>
    if (properties == null) {
        text("Not a data class")
        return
    }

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
        centered.row {
            gap = 0.px
            if (module.enableRendererSwitching) {
                subrendererSelector(
                    selectedRenderer = Constant(col.renderer(module)).withWrite { v ->
                        columns set columns().map {
                            if (it == col) col.copy(rendererSelected = v.name)
                            else it
                        }
                    },
                    elementRenderers = module.selectAll(col.ctx)
                )
            }
            button {
                centered.icon(Icon.close.copy(width = 1.rem, height = 1.rem), "Remove Column")
                onClick { columns set (columns() - col) }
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
                            (properties as Array<Field<T, *>>)
                                .walkDataClassPathsLimitedRecursion(innerSerializer)
                                .forEach { path ->
                                    val name = path.fields.joinToString(" - ") { it.displayName }
                                    shownWhen { name.contains(search(), ignoreCase = true) }.toggleButton {
                                        text(name)
                                        checked bind columns.contains(ColumnInfo(path, module))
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

    val tableColumns = remember {
        columns().map { col ->
            val plain = col.tableColumn(module)
            TableColumn(name = plain.name, sizing = plain.sizing, header = { headerControls(col, plain.name) }, render = plain.render)
        } + extraColumns + addColumn
    }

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
        rowContainer = rowContainer,
        onLastVisible = { index ->
            val list = items.state.raw as? LimitReactiveList<T>
            if (list != null && list.limit < index + 50) list.limit = index + 100
        },
    )
}

public fun FormModule.registerTable() {
    register(Selector(kind = StructureKind.LIST), TableRenderer)
}
