@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.optics.*
import com.lightningkite.services.data.*
import com.lightningkite.kiteui.*
import com.lightningkite.kiteui.ExperimentalKiteUi
import com.lightningkite.kiteui.forms.defaultColumns
import com.lightningkite.kiteui.forms.displayName
import com.lightningkite.kiteui.forms.naturalSort
import com.lightningkite.kiteui.forms.*
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.DangerSemantic
import com.lightningkite.kiteui.models.WarningSemantic
import com.lightningkite.kiteui.models.SelectedSemantic
import com.lightningkite.kiteui.models.ThemeDerivation
import com.lightningkite.kiteui.navigation.CanBlockBack
import com.lightningkite.kiteui.reactive.AppState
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
import com.lightningkite.reactive.context.awaitOnce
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

/** Whether a page can show [collectionName]'s changes as they happen, over its update socket. */
private fun ReactiveContext.offersLiveUpdates(collectionName: String): Boolean =
    adminServer().useLiveData && adminServer().models[collectionName]?.hasUpdatesWs == true

/**
 * Switches one page to live updates over the update socket (hidden when the collection has none),
 * and refreshes it on demand while it isn't live.
 */
fun ViewWriter.liveControls(collectionName: String, live: Signal<Boolean>, mc: ModelCache<*, *>) {
    shownWhen { offersLiveUpdates(collectionName) }.button {
        dynamicTheme { if (live()) SelectedSemantic else null }
        icon(Icon.sync, "Live updates")
        onClick { live.value = !live.value }
    }
    refreshButton(live, mc)
}

private fun ViewWriter.refreshButton(live: Signal<Boolean>, mc: ModelCache<*, *>) {
    shownWhen { !live() }.button {
        icon(refreshIcon, "Refresh")
        action = Action("Refresh", refreshIcon) { mc.invalidateAll() }
    }
}


private val statisticsIcon = Icon(1.5.rem, 1.5.rem, 0, -960, 960, 960, listOf("M640-160v-280h160v280H640Zm-240 0v-640h160v640H400Zm-240 0v-440h160v440H160Z"))

/**
 * The records a list shows: those matching [filter] and its text [search], each word of which must be in at least one of
 * [columns] that holds text (an AND of ORs).
 */
fun listCondition(filter: Condition<UnknownModel>, search: String, columns: List<AnyOptic<UnknownModel>>): Condition<UnknownModel> {
    if (search.isBlank()) return Condition.And(listOf(filter))
    val searched = Condition.And(search.split(' ').map { term ->
        columns.mapNotNull { column ->
            @Suppress("UNCHECKED_CAST")
            val path = column as Optic<UnknownModel, Any?>
            val baseSerialName = (path.serializer.nullElement() ?: path.serializer).descriptor.serialName.substringBefore('/')
            val searchPath = if (path.serializer.descriptor.isNullable) NotNullOptic(path) else path
            @Suppress("UNCHECKED_CAST")
            when {
                baseSerialName == "kotlin.String" -> searchPath.mapCondition(Condition.StringContains(term, ignoreCase = true) as Condition<Any?>)
                baseSerialName in IsRawString.serialNames -> (searchPath as Optic<UnknownModel, IsRawString>).raw
                    .mapCondition(Condition.StringContains(term, ignoreCase = true))
                else -> null
            }
        }.takeUnless { it.isEmpty() }?.let { Condition.Or(it) } ?: Condition.Always
    })
    return Condition.And(listOf(searched, filter))
}

/** "1 racer", "408 racers". */
fun KSerializer<*>.counted(count: Int): String =
    "$count " + (if (count == 1) displayName else displayName.pluralize()).lowercase()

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
@Routable("collections/{collectionName}")
class CollectionAdminPage(val collectionName: String) : Page, CanBlockBack {

    override val title: Reactive<String> = remember { collectionTitle(collectionName) }

    companion object {
        private const val DEBOUNCE_MS = 500L
        private const val EXPORT_LIMIT = 100_000
        /** Narrower than this, a list's records open in its place rather than beside it. */
        private val SIDE_BY_SIDE_FROM = 100.rem
    }

    /** The record chosen to show beside the list, by its ID as written in its own page's URL. */
    @QueryParameter("selected")
    val selectedId: Signal<String?> = Signal(null)

    /** Whether a new record is being filled in beside the list, in place of the selected one. */
    @QueryParameter("new")
    val creating: Signal<Boolean> = Signal(false)

    private sealed interface SidePane {
        data class Record(val id: String) : SidePane
        data object New : SidePane
    }

    /** What is beside the list, null for nothing: what the URL asks for, once what was there may be left; see [guardSidePane]. */
    private val shownPane = Signal<SidePane?>(null)

    /** The page in the side pane, whose unsaved changes leaving this page asks about. */
    private val opened = Signal<CanBlockBack?>(null)

    // [guardSidePane] sees each assignment as it's made, so the record is selected before the new one is left for it.
    private fun requestPane(pane: SidePane?) = when (pane) {
        SidePane.New -> creating.value = true
        is SidePane.Record -> {
            selectedId.value = pane.id
            creating.value = false
        }
        null -> {
            selectedId.value = null
            creating.value = false
        }
    }

    override fun onNavigateAwayAttempt(): Boolean = opened.value?.onNavigateAwayAttempt() ?: true

    /**
     * Follows [selectedId] and [creating] however they change (a row, Add, Close, the URL, back and forward), but asks
     * before discarding unsaved changes in the side pane; declined, they go back to what is shown.
     */
    private fun ElementWriter.CanAddTheme.guardSidePane() {
        reactive {
            val wanted = if (creating()) SidePane.New else selectedId()?.let { SidePane.Record(it) }
            val shown = shownPane.value
            if (wanted == shown) return@reactive
            if (opened.value?.onNavigateAwayAttempt() != false) {
                shownPane.value = wanted
                return@reactive
            }
            requestPane(shown)
            context.confirmDanger("Discard changes?", "Your changes to this record haven't been saved.", "Discard") {
                shownPane.value = wanted
                requestPane(wanted)
            }
        }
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

    fun showView(view: SavedView) {
        textSearch.value = view.search
        conditionString.value = view.condition
        sortString.value = view.sort
        columnsString.value = view.columns
    }

    /**
     * The ModelCache instance for this collection (nullable for existence check).
     * Returns null if the collection doesn't exist in the schema.
     */
    private val mcOrNull = remember {
        adminServer().models[collectionName]?.cache(adminAuthentication())
                as? ModelCache<UnknownModel, UnknownId>
    }

    override fun ElementWriter.CanAddTheme.render() {
        guardSidePane()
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
        val condition: MutableReactiveValue<Condition<UnknownModel>> =
            conditionString.lensJson(Condition.serializer(mc.serializer)) { Condition.Always }

        val sort: MutableReactiveValue<List<SortPart<UnknownModel>>> =
            sortString.lensJson(ListSerializer(SortPartSerializer(mc.serializer))) {
                mc.serializer.naturalSort()
            }

        @Suppress("UNCHECKED_CAST")
        val columns: MutableReactiveValue<List<ColumnInfo<UnknownModel>>> =
            columnsString.lensJson(ListSerializer(ColumnInfo.serializer(mc.serializer))) {
                mc.serializer.defaultColumns().map { ColumnInfo(it) }
            } as MutableReactiveValue<List<ColumnInfo<UnknownModel>>>

        private val conditionD = condition.debounce(DEBOUNCE_MS, scope)
        private val sortD = sort.debounce(DEBOUNCE_MS, scope)
        private val textSearchD = textSearch.debounce(DEBOUNCE_MS, scope)

        /**
         * Builds a complete Query from text search, condition, sort, and columns.
         * All parts are debounced to prevent query spam during rapid UI changes.
         */
        val query: Reactive<Query<UnknownModel>> = remember {
            Query(
                condition = listCondition(conditionD(), textSearchD(), columns().map { it.path }),
                orderBy = sortD()
            )
        }

        /** The page's list as a [SavedView] without a name, its parameters written as the page writes them. */
        val shownView: Reactive<SavedView> = remember {
            SavedView(
                name = "",
                collection = collectionName,
                condition = DefaultJson.encodeToString(Condition.serializer(mc.serializer), condition()),
                sort = DefaultJson.encodeToString(ListSerializer(SortPartSerializer(mc.serializer)), sort()),
                columns = DefaultJson.encodeToString(ListSerializer(ColumnInfo.serializer(mc.serializer)), columns()),
                search = textSearch(),
            )
        }

        fun ViewWriter.render() {
            // A record being edited beside the list stays there when the window narrows, rather than losing the edit.
            val sideBySide = remember {
                val editing = when (val page = opened()) {
                    is DetailAdminPage -> page.editing()
                    is NewItemAdminPage -> true
                    else -> false
                }
                adminSettings().sideBySide && (AppState.windowInfo().width >= SIDE_BY_SIDE_FROM || editing)
            }
            expanding.swapView {
                swapping(current = { sideBySide() }) { wide ->
                    if (wide) row {
                        weight(2f).col {
                            renderToolbar(wide = true)
                            renderSummary()
                            renderTable(wide = true)
                        }
                        weight(3f).shownWhen { shownPane() != null }.swapView {
                            swapping(current = { shownPane() }) { pane ->
                                when (pane) {
                                    null -> opened.value = null
                                    is SidePane.Record -> {
                                        val page = DetailAdminPage(collectionName, pane.id).also { it.closePane = { requestPane(null) } }
                                        opened.value = page
                                        with(page) { render() }
                                    }
                                    SidePane.New -> {
                                        val page = NewItemAdminPage(collectionName).also {
                                            it.conditionString.value = conditionString.value
                                            it.leavePane = { createdId ->
                                                // Cancelled, the record selected before, if any, is shown again.
                                                if (createdId == null) creating.value = false
                                                else requestPane(SidePane.Record(createdId))
                                            }
                                        }
                                        opened.value = page
                                        with(page) { render() }
                                    }
                                }
                            }
                        }
                    } else col {
                        opened.value = null
                        renderToolbar(wide = false)
                        renderSummary()
                        renderTable(wide = false)
                    }
                }
            }
        }

        private fun ViewWriter.renderToolbar(wide: Boolean) {
            rowCollapsingToColumn(50.rem) {
                expanding.fieldTheme.textInput {
                    hint = "Search ${mc.serializer.displayName.pluralize().lowercase()}"
                    content bind textSearch
                }

                row {
                    renderFilterButton()
                    renderSortButton()
                    expanding.frame {}
                    refreshButton(live, mc)
                    renderMoreMenu()

                    val mayCreate = shownWhen { permissionsOf(collectionName).create != Condition.Never }
                    if (wide) mayCreate.button {
                        icon(Icon.add, "Add New")
                        onClick { requestPane(SidePane.New) }
                    }
                    else mayCreate.link {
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
                            // A record's condition is edited by the simple filter unless another editor was chosen for it.
                            else form(forms, Condition.serializer(mc.serializer), condition)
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

        private val views = remember { savedViews().filter { it.collection == collectionName } }
        private val shownViewName = remember { views().find { it.showsSameAs(shownView()) }?.name }

        /** Built-in "is me" views and the saved views, then how the list is shown and whether it is live, statistics and the bulk actions, then the user's permissions. */
        private fun ViewWriter.renderMoreMenu() {
            menuButton {
                icon(Icon.moreVert, "More")
                requireClick = true
                opensMenu {
                    scrolling.col {
                        subtext("Views")
                        // Known once the server says who is signed in; the list doesn't wait for it.
                        colOfExpensive(remember { forms.isMeFilters(mc.serializer) }) { (label, mine) ->
                            button {
                                row {
                                    centered.icon(Icon.done.resize(1.rem), "Shown") { ::opacity { if (mine in condition().andParts()) 1.0 else 0.0 } }
                                    centered.text(label)
                                }
                                onClick {
                                    val parts = condition().andParts()
                                    condition.value = (if (mine in parts) parts - mine else parts + mine).joinedWithAnd()
                                    closePopovers()
                                }
                            }
                        }
                        colOfExpensive(views) { view ->
                            val problem = view.problemWarned(mc.serializer)
                            row {
                                expanding.button {
                                    enabled = problem == null
                                    row {
                                        centered.icon(Icon.done.resize(1.rem), "Shown") { ::opacity { if (shownViewName() == view.name) 1.0 else 0.0 } }
                                        centered.col {
                                            gap = 0.rem
                                            text(view.name)
                                            if (problem != null) subtext("Can't be opened.  $problem")
                                        }
                                    }
                                    onClick {
                                        showView(view)
                                        closePopovers()
                                    }
                                }
                                if (problem == null) {
                                    centered.button {
                                        icon(if (view.pinned) Icon.starFilled else Icon.star, if (view.pinned) "Unpin from Home" else "Pin to Home")
                                        onClick { changeSavedViews { all -> all.map { if (it == view) it.copy(pinned = !it.pinned) else it } } }
                                    }
                                    centered.button {
                                        text("Rename")
                                        onClick { nameViewDialog(view, renaming = view) }
                                    }
                                }
                                centered.button {
                                    icon(Icon.delete, "Delete view")
                                    onClick { changeSavedViews { it - view } }
                                }
                            }
                        }
                        menuItem(Icon.add, "Save current view…") { nameViewDialog(shownView(), renaming = null) }
                        separator()
                        subtext("Show as")
                        with(forms) { rendererChoices(page, forms.options(page)) }
                        separator()
                        shownWhen { offersLiveUpdates(collectionName) }.button {
                            row {
                                centered.icon(Icon.done.resize(1.rem), "On") { ::opacity { if (live()) 1.0 else 0.0 } }
                                centered.text("Live updates")
                            }
                            onClick {
                                live.value = !live.value
                                closePopovers()
                            }
                        }
                        link {
                            row {
                                centered.icon(statisticsIcon, "Statistics")
                                centered.text("Statistics")
                            }
                            ::to {
                                val condition = conditionString()
                                ;{ CollectionStatsPage(collectionName).also { it.conditionString.value = condition } }
                            }
                        }
                        menuItem(Icon.download, "Export...") { exportDialog() }
                        menuItem(Icon.upload, "Import...") { importDialog() }
                        menuItem(Icon.deleteForever, "Bulk Delete...", isDanger = true) { bulkDeleteDialog() }
                        separator()
                        renderPermissionsSection()
                    }
                }
            }
        }

        /** Asks for a name and saves [view] under it, in place of [renaming] if given, asking first before replacing another view of that name. */
        private fun ViewWriter.nameViewDialog(view: SavedView, renaming: SavedView?) = dialog { close ->
            col {
                h3(if (renaming == null) "Save view" else "Rename view")
                val name = Signal(view.name)
                fieldTheme.textInput {
                    hint = "Name"
                    content bind name
                }
                row {
                    expanding.button {
                        centered.text("Cancel")
                        onClick { close() }
                    }
                    expanding.important.button {
                        ::enabled { name().isNotBlank() }
                        centered.text("Save")
                        onClick {
                            val named = view.copy(name = name.value.trim())
                            val clash = savedViews().find { it != renaming && it.collection == collectionName && it.name == named.name }
                            fun save() = changeSavedViews { all ->
                                val kept = all - setOfNotNull(clash)
                                if (renaming == null) kept + named else kept.map { if (it == renaming) named else it }
                            }
                            close()
                            if (clash == null) save()
                            else context.confirmDanger("Replace \"${named.name}\"?", "There is already a view with this name.", "Replace") { save() }
                        }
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
                shownWhen { loadedPermissions()[collectionName]?.isFailure == true }.text("Couldn't be loaded.")
                val permissions = remember { permissionsOf(collectionName) }

                // A mask applies unless its condition holds, and a rule restricts only when its conditions can fail.
                val hiddenFields = remember {
                    permissions().readMask.pairs
                        .filter { (unless, _) -> unless.simplifyForReading() != Condition.Always }
                        .flatMap { (_, masking) -> masking.affectsPaths() }
                        .map { path -> path.joinToString("'s ") { it.displayName } }
                        .distinct()
                }
                val restrictedFields = remember {
                    permissions().updateRestrictions.fields
                        .filter { it.requires.simplifyForReading() != Condition.Always || it.limitedTo.simplifyForReading() != Condition.Always }
                        .map { rule -> rule.property.properties.joinToString("'s ") { it.displayName } }
                        .distinct()
                }

                permissionRow("Read") { permissions().read.simplifyForReading().toHumanReadableString() }
                permissionRow("Hidden fields", visibleIf = { hiddenFields().isNotEmpty() }) { hiddenFields().joinToString(", ") }
                permissionRow("Create") { permissions().create.simplifyForReading().toHumanReadableString() }
                permissionRow("Update") { permissions().update.simplifyForReading().toHumanReadableString() }
                permissionRow("Restricted fields", visibleIf = { restrictedFields().isNotEmpty() }) { restrictedFields().joinToString(", ") }
                permissionRow("Delete") { permissions().delete.simplifyForReading().toHumanReadableString() }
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

        private fun ViewWriter.renderSummary() {
            rowWrapping {
                centered.shownWhen { shownViewName() != null }.card.text { ::content { shownViewName() ?: "" } }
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
                            !hasTextSearch && !hasFilter -> "Showing all ${mc.serializer.counted(itemCount())}"
                            hasTextSearch && !hasFilter -> "Showing ${mc.serializer.counted(itemCount())} matching \"$ts\""
                            !hasTextSearch && hasFilter -> "Showing ${mc.serializer.counted(itemCount())} where"
                            else -> "Showing ${mc.serializer.counted(itemCount())} matching \"$ts\" where"
                        }
                    }
                }
                with(forms) { centered.conditionChips(condition) }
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

        /** The list as the page draws it, for choosing among the library's ways of showing it. */
        val page = RenderContext(ListSerializer(mc.serializer), place = Place.Page, route = "collections/$collectionName")

        /**
         * The chosen way of showing the list.  The table is drawn here by [renderTable] rather than by the library's
         * table renderer, which can't yet take columns, row links or paging.  The rows link to their records, or,
         * [wide], select the one shown beside the list.
         */
        @Suppress("UNCHECKED_CAST")
        private fun ViewWriter.renderTable(wide: Boolean) {
            fun idOf(row: UnknownModel) = UrlProperties.encodeToString(mc.serializer._id().serializer, row._id)
            val items = remember { mc.query(query(), if (live()) RefreshPolicy.LIVE else RefreshPolicy(Duration.ZERO, 5.minutes)) }
            val chosen = forms.chosen(page)
            expanding.swapView {
                swapping(current = { chosen().id == TableViewRenderer.id }) { isTable ->
                    if (isTable) renderTable(
                        module = forms,
                        innerSerializer = mc.serializer,
                        items = items,
                        columns = columns as MutableReactive<List<ColumnInfo<UnknownModel>>>,
                        linkTo = if (wide) null else { row ->
                            val id = idOf(row)
                            ;{ DetailAdminPage(collectionName, id) }
                        },
                        action = if (!wide) null else { row -> requestPane(SidePane.Record(idOf(row))) },
                        rowTheme = { if (wide && shownPane() == SidePane.Record(idOf(it))) SelectedSemantic else ThemeDerivation.None },
                    )
                    else scrolling.col {
                        val rows = remember { items()() }
                        forms.view(page, rows)()
                        // The library's collection views get only the rows loaded so far (how they would page through a
                        // server is still open), so a full page says so and loads more on request.
                        val full = remember { rows().size >= items().limit }
                        shownWhen { full() }.row {
                            centered.subtext { ::content { "Showing the first ${rows().size}." } }
                            button {
                                text("Show more")
                                onClick { items.awaitOnce().let { it.limit(it.limit + 100) } }
                            }
                        }
                    }
                }
            }
        }

        fun ViewWriter.exportDialog() = dialog { close ->
            col {
                h2("Export")
                text("Exports the items matching the current search and filter, up to ${EXPORT_LIMIT.toString().reversed().chunked(3).joinToString(",").reversed()}, as CSV.")

                val asShown = Signal(true)
                radioToggleButton {
                    col {
                        gap = 0.rem
                        text("As shown")
                        subtext("The visible columns, worded as the table shows them, for reading or a spreadsheet.")
                    }
                    checked bind asShown.equalTo(true)
                }
                radioToggleButton {
                    col {
                        gap = 0.rem
                        text("Raw, re-importable")
                        subtext("Every field as stored, in the format Import reads back.")
                    }
                    checked bind asShown.equalTo(false)
                }
                // Unknown permissions might mask something too.
                val masksSomething = remember { loadedPermissions()[collectionName]?.getOrNull()?.readMask?.pairs?.isNotEmpty() ?: true }
                shownWhen { !asShown() && masksSomething() }.themed(WarningSemantic).subtext(
                    "Some fields are hidden from you, so the file holds placeholders for them, and importing it would write those over the real values."
                )
                suspend fun csv(): String {
                    // Straight from the server: the cache answers at once with the rows the table has loaded so far.
                    val data = mc.uncached.query(query().copy(limit = EXPORT_LIMIT))
                    return if (asShown.value) forms.exportCsv(data, columns())
                    else createCsvFormat().encodeToString(ListSerializer(mc.serializer), data)
                }

                important.button {
                    centered.text("Download CSV")
                    action = Action("Download", Icon.download) {
                        ExternalServices.download("${mc.serializer.displayName.pluralize().lowercase().replace(' ', '-')}.csv", csv().toBlob("text/csv"), DownloadLocation.Downloads)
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
                        ExternalServices.setClipboardText(csv())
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
                                val c = query().condition.simplifyForReading()
                                when (c) {
                                    Condition.Always -> "This will delete ALL ${mc.serializer.counted(itemCount())} in the collection."
                                    Condition.Never -> "No items will be deleted."
                                    else -> "This will delete ${mc.serializer.counted(itemCount())} where ${c.toHumanReadableString()}"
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
