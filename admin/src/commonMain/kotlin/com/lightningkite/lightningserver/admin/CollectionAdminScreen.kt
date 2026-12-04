package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.optics.*
import com.lightningkite.services.data.*
import com.lightningkite.kiteui.*
import com.lightningkite.kiteui.forms.defaultColumns
import com.lightningkite.kiteui.forms.displayName
import com.lightningkite.kiteui.forms.naturalSort
import com.lightningkite.kiteui.forms.*
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.DangerSemantic
import com.lightningkite.kiteui.models.SelectedSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.navigation.UrlProperties
import com.lightningkite.kiteui.navigation.encodeToString
import com.lightningkite.kiteui.navigation.pageNavigator
import com.lightningkite.kiteui.reactive.Action
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kotlinx.serialization.csv.CsvFormat
import com.lightningkite.kotlinx.serialization.csv.StringDeferringConfig
import com.lightningkite.services.database.*
import com.lightningkite.lightningserver.db.RefreshPolicy
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.*
import com.lightningkite.reactive.extensions.debounce
import com.lightningkite.reactive.extensions.equalTo
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Whether filter menus show the "Fill In The Blank" editor instead of the simple one, for the rest of the session. */
private val advancedFilter = Signal(false)

private val refreshIcon = Icon(1.5.rem, 1.5.rem, 0, -960, 960, 960, listOf("M480-160q-134 0-227-93t-93-227q0-134 93-227t227-93q69 0 132 28.5T720-690v-110h80v280H520v-80h168q-32-56-87.5-88T480-720q-100 0-170 70t-70 170q0 100 70 170t170 70q77 0 139-44t87-116h84q-28 106-114 173t-196 67Z"))

/**
 * Switches one page to live updates over the update socket (hidden when the collection has none),
 * and refreshes it on demand while it isn't live.
 */
fun ViewWriter.liveControls(collectionName: String, live: Signal<Boolean>, mc: ModelCache<*, *>) {
    shownWhen { adminServer().useLiveData && adminServer().models[collectionName]?.hasUpdatesWs == true }.button {
        dynamicTheme { if (live()) SelectedSemantic else null }
        icon(Icon.sync, "Live updates")
        onClick { live.value = !live.value }
    }
    shownWhen { !live() }.button {
        icon(refreshIcon, "Refresh")
        action = Action("Refresh", refreshIcon) { mc.invalidateAll() }
    }
}


/**
 * Main CRUD screen for managing a collection in the admin panel.
 *
 * This screen provides a full-featured data table with:
 * - Text search across visible columns
 * - Advanced filtering via condition builder
 * - Multi-field sorting
 * - Customizable column selection
 * - Bulk operations (import/export CSV, bulk delete)
 * - Real-time updates via ModelCache
 * - Permission-aware display
 *
 * All filter/sort/column state is persisted in URL query parameters for bookmarkability.
 *
 * @param collectionName The collection identifier from the server schema
 */
// by Claude - refactored to use inner CollectionContents class for cleaner reactive bindings
@Routable("collections/{collectionName}")
class CollectionAdminPage(val collectionName: String) : Page {

    override val title: Reactive<String> = remember { collectionTitle(collectionName) }

    companion object {
        private const val DEBOUNCE_MS = 500L
        private const val EXPORT_LIMIT = 100_000
    }

    /** Text search query - searches across visible string columns */
    @QueryParameter("query")
    val textSearch: Signal<String> = Signal("")

    /** Serialized Condition for filtering - supports complex queries */
    @QueryParameter("condition")
    val conditionString: Signal<String?> = Signal(null)

    /** Serialized list of SortPart for ordering results */
    @QueryParameter("sort")
    val sortString: Signal<String?> = Signal(null)

    /** Serialized list of Optic for visible columns */
    @QueryParameter("columns")
    val columnsString: Signal<String?> = Signal(null)

    @QueryParameter("live")
    val live: Signal<Boolean> = Signal(false)

    /**
     * The ModelCache instance for this collection (nullable for existence check).
     * Returns null if the collection doesn't exist in the schema.
     */
    private val mcOrNull = remember {
        adminServer().models[collectionName]?.cache(adminAuthentication())
                as? ModelCache<UnknownModel, UnknownId>
    }

    override fun ElementWriter.CanAddTheme.render() {
        col {
            reactive<Unit> {
                clearChildren()
                val mc = mcOrNull()
                if (mc == null) {
                    renderNotFound()
                    return@reactive
                }
                CollectionContents(mc, adminFormModule(), this@col).run { render() }
            }
        }
    }

    private fun ViewWriter.renderNotFound() {
        centered.col {
            h2("Collection Not Found")
            text("The collection '$collectionName' does not exist or is not accessible.")
            button {
                text("Go Home")
                onClick { pageNavigator.reset(HomePage()) }
            }
        }
    }

    /**
     * Inner component with ModelCache and FormModule as fixed constructor params.
     * All reactive bindings become simple properties instead of functions.
     */
    private inner class CollectionContents(
        val mc: ModelCache<UnknownModel, UnknownId>,
        val forms: FormModule,
        val scope: CoroutineScope
    ) {
        // by Claude - converted from functions to properties since mc/forms are now in scope
        val condition: MutableReactiveValue<Condition<UnknownModel>> =
            conditionString.lensJson(Condition.serializer(mc.serializer)) { Condition.Always }

        val sort: MutableReactiveValue<List<SortPart<UnknownModel>>> =
            sortString.lensJson(ListSerializer(SortPartSerializer(mc.serializer))) {
                mc.serializer.naturalSort()
            }

        @Suppress("UNCHECKED_CAST")
        val columns: MutableReactiveValue<List<ColumnInfo<UnknownModel>>> =
            columnsString.lensJson(ListSerializer(ColumnInfo.serializer(mc.serializer))) {
                mc.serializer.defaultColumns().map { ColumnInfo(it, forms) }
            } as MutableReactiveValue<List<ColumnInfo<UnknownModel>>>

        private val conditionD = condition.debounce(DEBOUNCE_MS, scope)
        private val sortD = sort.debounce(DEBOUNCE_MS, scope)

        /**
         * Builds a complete Query from text search, condition, sort, and columns.
         * All parts are debounced to prevent query spam during rapid UI changes.
         */
        val query: Reactive<Query<UnknownModel>> = remember {
            Query(
                condition = Condition.And(
                    listOfNotNull(
                        buildTextSearchCondition(),
                        conditionD()
                    )
                ),
                orderBy = sortD()
            )

        }

        private val textSearchD = textSearch.debounce(DEBOUNCE_MS, scope)
        /**
         * Builds a text search condition from the current search text: each word must match at least one
         * visible string column (AND of ORs).
         */
        private fun ReactiveContext.buildTextSearchCondition(): Condition<UnknownModel>? {
            val text = textSearchD().takeUnless { it.isBlank() } ?: return null
            val cols = columns()
            return text.split(' ').map { term ->
                cols.mapNotNull { c ->
                    @Suppress("UNCHECKED_CAST")
                    val path = c.path as Optic<UnknownModel, Any?>
                    val baseSerialName = path.serializer
                        .let { it.nullElement() ?: it }
                        .descriptor.serialName.substringBefore('/')

                    val searchPath = if (path.serializer.descriptor.isNullable) {
                        NotNullOptic(path)
                    } else {
                        path
                    }

                    @Suppress("UNCHECKED_CAST")
                    when {
                        baseSerialName == "kotlin.String" -> searchPath.mapCondition(
                            Condition.StringContains(term, ignoreCase = true) as Condition<Any?>
                        )
                        baseSerialName in IsRawString.serialNames -> (searchPath as Optic<UnknownModel, IsRawString>).raw
                            .mapCondition(Condition.StringContains(term, ignoreCase = true))
                        else -> null
                    }
                }.takeUnless { it.isEmpty() }?.let { Condition.Or(it) } ?: Condition.Always
            }.let { Condition.And(it) }
        }

        fun ViewWriter.render() {
            renderToolbar()
            renderSummary()
            renderTable()
        }

        private fun ViewWriter.renderToolbar() {
            rowCollapsingToColumn(50.rem) {
                expanding.fieldTheme.textInput {
                    hint = "Search ${mc.serializer.displayName.pluralize().lowercase()}"
                    content bind textSearch
                }

                row {
                    renderFilterButton()
                    renderSortButton()


                    liveControls(collectionName, live, mc)
                    renderBulkActionsMenu()

                    shownWhen { loadedPermissions()[collectionName]?.create != Condition.Never }.link {
                        icon(Icon.add, "Add New")
                        to = {
                            NewItemAdminPage(collectionName).apply {
                                conditionString.value = this@CollectionAdminPage.conditionString.value
                            }
                        }
                    }
                }
            }
        }

        @Suppress("UNCHECKED_CAST")
        private fun ViewWriter.renderFilterButton() {
            menuButton {
                dynamicTheme { if (condition() != Condition.Always) SelectedSemantic else null }
                icon(Icon.filterList, "Filter")
                requireClick = true
                opensMenu {
                    col {
                        row {
                            radioToggleButton { text("Simple"); checked bind advancedFilter.equalTo(false) }
                            radioToggleButton { text("Advanced"); checked bind advancedFilter.equalTo(true) }
                        }
                        swapping(current = { advancedFilter() }) { advanced ->
                            if (advanced) form(forms, Condition.And.serializer(mc.serializer), condition.lens(
                                get = { it as? Condition.And ?: Condition.And(listOf(it)) },
                                set = { it }
                            ))
                            else SimpleConditionRenderer.form(
                                RenderContext(Condition.serializer(mc.serializer) as KSerializer<Condition<Any?>>),
                                condition as MutableReactive<Condition<Any?>>,
                                forms,
                            )()
                        }
                    }
                }
            }
        }

        private fun ViewWriter.renderSortButton() {
            menuButton {
                dynamicTheme { if (sort() != mc.serializer.naturalSort()) SelectedSemantic else null }
                icon(Icon.sort, "Sort")
                requireClick = true
                opensMenu {
                    form(forms, ListSerializer(SortPartSerializer(mc.serializer)), sort)
                }
            }
        }

        private fun ViewWriter.renderBulkActionsMenu() {
            menuButton {
                icon(Icon.moreVert, "Bulk Actions")
                requireClick = true
                opensMenu {
                    col {
                        menuItem(Icon.info, "Statistics") { pageNavigator.navigate(CollectionStatsPage(collectionName)) }
                        menuItem(Icon.download, "Export...") { exportDialog() }
                        menuItem(Icon.upload, "Import...") { importDialog() }
                        menuItem(Icon.deleteForever, "Bulk Delete...", isDanger = true) { bulkDeleteDialog() }
                        separator()
                        renderPermissionsSection()
                    }
                }
            }
        }

        private fun ViewWriter.menuItem(icon: Icon, label: String, isDanger: Boolean = false, action: suspend () -> Unit) {
            button {
                if (isDanger) themeChoice += DangerSemantic
                row {
                    centered.icon(icon, label)
                    centered.text(label)
                }
                onClick(label) { action() }
            }
        }

        private fun ViewWriter.renderPermissionsSection() {
            col {
                subtext("My Permissions")
                val permissions = remember { loadedPermissions().get(collectionName) ?: ModelPermissions() }

                permissionRow("Read") { permissions().read.simplify().friendly() }
                permissionRow(
                    "Restricted fields",
                    visibleIf = { permissions().readMask.pairs.isNotEmpty() }
                ) {
                    permissions().readMask.pairs
                        .flatMap { it.first.readPaths() }
                        .joinToString(", ") { it.properties.joinToString("'s ") { it.displayName } }
                }
                permissionRow("Create") { permissions().create.simplify().friendly() }
                permissionRow("Update") { permissions().update.simplify().friendly() }
                permissionRow(
                    "Restricted fields",
                    visibleIf = { permissions().updateRestrictions.fields.isNotEmpty() }
                ) {
                    permissions().updateRestrictions.fields
                        .joinToString(", ") { it.property.properties.joinToString("'s ") { it.displayName } }
                }
                permissionRow("Delete") { permissions().delete.simplify().friendly() }
            }
        }

        private fun ViewWriter.permissionRow(
            key: String,
            visibleIf: ReactiveContext.() -> Boolean = { true },
            value: ReactiveContext.() -> String
        ) {
            row {
                ::shown { visibleIf() }
                expanding.text {
                    wraps = false
                    content = key
                }
                text {
                    wraps = false
                    ::content { value() }
                }
            }
        }

        /** "1 racer", "408 racers". */
        private fun counted(count: Int): String =
            "$count " + (if (count == 1) mc.serializer.displayName else mc.serializer.displayName.pluralize()).lowercase()

        private fun ViewWriter.renderSummary() {
            rowWrapping {
                centered.subtext {
                    val itemCount = rememberSuspending {
                        val q = query.invoke()
                        mc.uncached.count(q.condition)
                    }
                    ::content {
                        val c = condition()
                        val ts = textSearch()
                        val hasTextSearch = ts.isNotBlank()
                        val hasFilter = c != Condition.Always

                        when {
                            c == Condition.Never -> "Showing NO ITEMS where"
                            !hasTextSearch && !hasFilter -> "Showing all ${counted(itemCount())}"
                            hasTextSearch && !hasFilter -> "Showing ${counted(itemCount())} matching \"$ts\""
                            !hasTextSearch && hasFilter -> "Showing ${counted(itemCount())} where"
                            else -> "Showing ${counted(itemCount())} matching \"$ts\" where"
                        }
                    }
                }
                centered.conditionChips(condition)
                // The row's gap separates this from what's before it, so it starts with no comma.
                centered.shownWhen { sort().isNotEmpty() }.subtext {
                    ::content {
                        "sorted by " + sort().joinToString(", ") {
                            it.field.properties.joinToString("'s ") { it.displayName } + if (it.ascending) " ascending" else " descending"
                        }
                    }
                }
                unpadded.button {
                    centered.icon(Icon.close.copy(width = 0.75.rem, height = 0.75.rem), "Clear search, filter and sort")
                    ::visible { textSearch().isNotBlank() || condition() != Condition.Always || sort() != mc.serializer.naturalSort() }
                    onClick {
                        textSearch.value = ""
                        condition.value = Condition.Always
                        sort.value = mc.serializer.naturalSort()
                    }
                }
            }
        }

        @Suppress("UNCHECKED_CAST")
        private fun ViewWriter.renderTable() {
            expanding.renderTable(
                module = forms,
                innerSerializer = mc.serializer,
                items = remember { mc.query(query(), if (live()) RefreshPolicy.LIVE else RefreshPolicy(Duration.ZERO, 5.minutes)) },
                columns = columns as MutableReactive<List<ColumnInfo<UnknownModel>>>,
                linkTo = {
                    val id = UrlProperties.encodeToString(mc.serializer._id().serializer, it._id)
                    return@renderTable { DetailAdminPage(collectionName, id) }
                }
            )
        }

        fun ViewWriter.exportDialog() = dialog { close ->
            col {
                h2("Export")
                text("Exports the items matching the current search and filter, up to ${EXPORT_LIMIT.toString().reversed().chunked(3).joinToString(",").reversed()}, as CSV.")

                important.button {
                    centered.text("Direct CSV")
                    action = Action("Download", Icon.download) {
                        val csv = createCsvFormat()
                        val data = mc.query(query().copy(limit = EXPORT_LIMIT))()
                        val content = csv.encodeToString(ListSerializer(mc.serializer), data)
                        ExternalServices.download("${mc.serializer.displayName.pluralize().lowercase().replace(' ', '-')}.csv", content.toBlob("text/csv"), DownloadLocation.Downloads)
                        close()
                    }
                }

                important.button {
                    val success = Signal(false)
                    row {
                        expanding.stack()
                        centered.text("Copy CSV to Clipboard")
                        onlyWhen { success() }.icon(Icon.done, "Done")
                        expanding.stack()
                    }
                    action = Action("Copy", Icon.download) {
                        val csv = createCsvFormat()
                        val data = mc.query(query().copy(limit = EXPORT_LIMIT))()
                        val content = csv.encodeToString(ListSerializer(mc.serializer), data)
                        ExternalServices.setClipboardText(content)
                        success.value = true
                        close()
                    }
                }
                cancelButton(close)
            }
        }

        fun ViewWriter.importDialog() = dialog { close ->
            col {
                h2("Import")
                text("Creates one ${mc.serializer.displayName} per row of a CSV file, in the same format Export produces.")
                destructiveActionsLockedNotice()
                important.button {
                    centered.text("Upload Direct CSV")
                    ::enabled { unlockDestructiveActions() }
                    action = Action("Upload", Icon.upload) {
                        val file = ExternalServices.requestFile(listOf("text/csv")) ?: return@Action
                        val csv = createCsvFormat()
                        val text = file.text()
                        val items = csv.decodeFromString(ListSerializer(mc.serializer), text)

                        confirmDanger("Upload ${items.size} items?", "Are you sure you want to upload these items?") {
                            mc.bulkInsert(items)
                        }
                        close()
                    }
                }
                cancelButton(close)
            }
        }

        fun ViewWriter.bulkDeleteDialog() = dialog { close ->
            col {
                h2("Bulk Delete")
                // Its own column: the reactive clears its parent, which would take the heading with it.
                col {
                    reactive<Unit> {
                        clearChildren()

                        val itemCount = rememberSuspending {
                            val c = query().condition
                            mc.uncached.count(c)
                        }

                        subtext {
                            ::content {
                                val c = query().condition.simplify()
                                when (c) {
                                    Condition.Always -> "This will delete ALL ${counted(itemCount())} in the collection."
                                    Condition.Never -> "No items will be deleted."
                                    else -> "This will delete ${counted(itemCount())} where ${c.friendly()}"
                                }
                            }
                        }

                        destructiveActionsLockedNotice()
                        danger.button {
                            centered.text("Delete All Matching Items")
                            ::enabled { unlockDestructiveActions() }
                            action = Action("Delete", Icon.deleteForever) {
                                val c = query().condition
                                confirmDanger(
                                    "Delete all matching items?",
                                    "Are you sure you want to delete all items matching the current query? This action cannot be undone."
                                ) {
                                    mc.uncached.bulkDelete(c)
                                    mc.invalidateAll()
                                }
                                close()
                            }
                        }
                        cancelButton(close)
                    }
                }
            }
        }

        private fun ViewWriter.cancelButton(close: () -> Unit) {
            button {
                centered.text("Cancel")
                onClick { close() }
            }
        }

        /** Says why a destructive button is disabled, while it is. */
        private fun ViewWriter.destructiveActionsLockedNotice() {
            shownWhen { !unlockDestructiveActions() }.subtext("Locked.  Turn on 'Enable destructive actions' on the Home page to use this.")
        }

        private fun createCsvFormat() = CsvFormat(StringDeferringConfig(DefaultJson.serializersModule, ignoreUnknownKeys = true))
    }
}
