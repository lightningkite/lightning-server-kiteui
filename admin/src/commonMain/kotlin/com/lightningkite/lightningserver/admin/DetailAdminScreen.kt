@file:OptIn(ExperimentalUuidApi::class)

package com.lightningkite.lightningserver.admin

import com.lightningkite.kiteui.ExternalServices
import com.lightningkite.kiteui.QueryParameter
import com.lightningkite.kiteui.ExperimentalKiteUi
import com.lightningkite.kiteui.Routable
import com.lightningkite.kiteui.forms.ColumnInfo
import com.lightningkite.kiteui.models.Align
import com.lightningkite.kiteui.views.l2.TableColumn
import com.lightningkite.kiteui.reactive.AppState
import com.lightningkite.kiteui.models.plus
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.SizeConstraints
import com.lightningkite.kiteui.forms.TableViewRenderer
import com.lightningkite.kiteui.forms.Place
import com.lightningkite.kiteui.forms.RenderContext
import com.lightningkite.kiteui.forms.RendererId
import com.lightningkite.kiteui.forms.ViewRenderer
import com.lightningkite.kiteui.forms.rendererChoices
import com.lightningkite.kiteui.forms.rendererMenu
import com.lightningkite.kiteui.models.H2Semantic
import com.lightningkite.kiteui.models.HeaderSemantic
import kotlinx.serialization.builtins.ListSerializer
import com.lightningkite.kiteui.forms.FormModule
import com.lightningkite.kiteui.forms.ReverseRelation
import com.lightningkite.kiteui.forms.defaultColumns
import com.lightningkite.kiteui.forms.editableColumns
import com.lightningkite.kiteui.forms.defaultTitleFields
import com.lightningkite.kiteui.forms.displayName
import com.lightningkite.kiteui.forms.elementShowing
import com.lightningkite.kiteui.forms.fieldView
import com.lightningkite.kiteui.forms.fieldsForm
import com.lightningkite.kiteui.forms.fieldsView
import com.lightningkite.kiteui.forms.naturalSort
import com.lightningkite.kiteui.forms.pluralize
import com.lightningkite.kiteui.forms.reverseRelations
import com.lightningkite.kiteui.forms.statusChips
import com.lightningkite.kiteui.forms.titleOf
import com.lightningkite.kiteui.models.ErrorSemantic
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.*
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.l2.dialog
import com.lightningkite.kiteui.views.l2.linkTo
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.kiteui.views.l2.table
import com.lightningkite.kiteui.views.l2.toast
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.lightningserver.db.RefreshPolicy
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.extensions.notNull
import com.lightningkite.reactive.lensing.validation.IssueTracking
import com.lightningkite.reactive.lensing.validation.ValidatedDraft
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ConditionSerializer
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.Query
import com.lightningkite.services.database._id
import com.lightningkite.services.database.default
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.KSerializer
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private val pencilIcon = Icon(1.rem, 1.rem, 0, -960, 960, 960, listOf("M180-180h44l472-471-44-44-472 471v44Zm-60 60v-128l575-574q8-8 19-12.5t23-4.5q11 0 22 4.5t20 12.5l44 44q9 9 13 20t4 22q0 11-4.5 22.5T823-694L248-120H120Zm659-617-41-41 41 41Zm-105 64-22-22 44 44-22-22Z"))

/**
 * For the top of a record's form: once a save was attempted (KiteUI's `submitAttempted`) and [record] has issues,
 * "Not saved." with how many problems and a line for each; clicking a line brings the field showing it into view.
 * Write it before the form, in the same container, so the form's fields are found.
 */
internal fun ViewWriter.notSavedSummary(record: IssueTracking) = run {
    // Read first, so it is kept on the container the fields are then written in.
    val formContext = context
    val submitAttempted = context.submitAttempted
    val lines = remember { record.issues().flatMap { issue -> issue.description.lines().map { issue to it } } }
    shownWhen { submitAttempted() && lines().isNotEmpty() }.themed(ErrorSemantic).col {
        text { ::content { lines().size.let { if (it == 1) "Not saved. 1 problem:" else "Not saved. $it problems:" } } }
        colOfExpensive(lines) { (issue, line) ->
            button {
                text(line)
                onClick { formContext.elementShowing(issue)?.scrollIntoView(horizontal = null, vertical = Align.Center) }
            }
        }
    }
}

/** A record, read first; "Edit" switches to its form, which Save or Cancel leaves. */
@Routable("collections/{collectionName}/detail/{itemId}")
class DetailAdminPage(val collectionName: String, val itemId: String) : Page, CanBlockBack {
    @QueryParameter("live")
    val live: Signal<Boolean> = Signal(false)

    /** In the URL, so a link can open the record straight into its form. */
    @QueryParameter("edit")
    val editing: Signal<Boolean> = Signal(false)

    /** Set when the record is shown beside its list rather than as the page: closes it there. */
    var closePane: (() -> Unit)? = null

    private val mcOrNull = remember { adminServer().models[collectionName]?.cache(adminAuthentication()) as? ModelCache<UnknownModel, UnknownId> }
    private val mc = remember { mcOrNull()!! }

    // Made per render, not once per page: browser back re-renders this same page, and a draft that outlived its
    // listeners came back holding the abandoned edit, and blank after Cancel.
    private var shownDraft: ValidatedDraft<UnknownModel>? = null

    // Not changesMade, which is only current while something listens to it.  An edit stays in the draft's state
    // whether or not anything listens, and differs from the published state even once that is no longer current.
    override fun onNavigateAwayAttempt(): Boolean =
        shownDraft?.let { it.state.getOrNull() == it.published.state.getOrNull() } ?: true

    override val title: Reactive<String> = remember {
        val type = itemTypeTitle(collectionName)
        val mc = mcOrNull() ?: return@remember type
        val item = mc.ref(DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId))() ?: return@remember type
        val name = mc.serializer.titleOf(item)
        if (name.isBlank()) type else "$type: $name"
    }

    override fun ElementWriter.CanAddTheme.render() {
        context.submitAttempted = Signal(false)
        scrolling.col {
            reactive {
                clearChildren()
                if (mcOrNull() == null) {
                    centered.col {
                        h2("Collection Not Found")
                        text("The collection '$collectionName' does not exist or is not accessible.")
                        button {
                            text("Go Home")
                            onClick { pageNavigator.reset(HomePage()) }
                        }
                    }
                    return@reactive
                }
                renderContent()
            }
        }
    }

    private fun RowOrCol.renderContent() {
        val tracked = remember {
            val mc = mc()
            val actualId = DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
            if (live()) mc.ref(actualId, RefreshPolicy.LIVE) else mc.ref(actualId)
        }
        // Only flips when the item appears or disappears, so edits aren't interrupted by updates.
        val exists = remember { tracked()() != null }
        val item = Draft(remember {
            val mc = mc()
            val actualId = DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
            tracked().notNull(mc.serializer._id().setCopy(mc.serializer.default(), actualId))
        }.flatten()).validated()
        shownDraft = item
        val permissions = remember { permissionsOf(collectionName) }
        val canUpdate = remember { permissions().update(item.published()) }
        val editingNow = remember { editing() && canUpdate() }
        card.col {
            reactive {
                clearChildren()
                val forms = adminFormModule()
                val mc = mc()
                if (!exists()) {
                    h2("${mc.serializer.displayName} Not Found")
                    text("There is no ${mc.serializer.displayName} with the ID '$itemId'.  It may have been deleted.")
                    link {
                        text("Back to ${mc.serializer.displayName.pluralize()}")
                        to = { CollectionAdminPage(collectionName) }
                    }
                    return@reactive
                }
                // Reading, editing and the menu share this, and so one remembered choice.
                val record = RenderContext(mc.serializer, place = Place.Detail)
                rowWrapping {
                    gap = 0.5.rem
                    // Beside the list, a link to it would lose the list's filters.
                    if (closePane != null) centered.subtext(mc.serializer.displayName.pluralize())
                    else centered.unpadded.link {
                        row {
                            gap = 0.25.rem
                            centered.icon(Icon.chevronLeft.resize(1.rem), "Back to list")
                            centered.subtext(mc.serializer.displayName.pluralize())
                        }
                        to = { CollectionAdminPage(collectionName) }
                    }
                    centered.subtext("/")
                    centered.subtext(mc.serializer.displayName)
                    // A UUID tells the reader nothing; other IDs (a slug, a name) may.
                    if (Uuid.parseOrNull(itemId) == null) centered.subtext(itemId)
                    centered.unpadded.button {
                        val copied = Signal(false)
                        centered.icon { ::source { if (copied()) Icon.done.resize(1.rem) else Icon.copy.resize(1.rem) } }
                        onClick("Copy ID") {
                            ExternalServices.setClipboardText(itemId)
                            copied.value = true
                        }
                    }
                }
                rowCollapsingToColumn(48.rem) {
                    expanding.col {
                        gap = 0.25.rem
                        val untitled = remember { mc.serializer.titleOf(item.published()).isBlank() }
                        themed(HeaderSemantic + H2Semantic).swapView {
                            swapping(current = { untitled() }) { untitled ->
                                if (untitled) text(mc.serializer.displayName)
                                else forms.view(RenderContext(mc.serializer, place = Place.Title), item.published)()
                            }
                        }
                        with(forms) { statusChips(item, mc.serializer) }
                    }
                    atTop.rowWrapping {
                        shownWhen { canUpdate() && !editingNow() }.important.button {
                            row {
                                centered.icon(pencilIcon, "Edit")
                                centered.text("Edit")
                            }
                            onClick { editing.value = true }
                        }
                        val canDelete = remember { permissions().delete(item.published()) }
                        val viewers = forms.options(record)
                        val editors = forms.editOptions(record)
                        val offersChoice = remember { (if (editingNow()) editors else viewers).size >= 2 }
                        shownWhen { canDelete() || offersChoice() || adminServer().itemActions[collectionName].orEmpty().isNotEmpty() }.menuButton {
                            row {
                                centered.icon(Icon.moreVert.resize(1.rem), "Actions")
                                centered.text("Actions")
                            }
                            requireClick = true
                            opensMenu {
                                col {
                                    itemActionButtons(collectionName, itemId)
                                    shownWhen { offersChoice() }.col {
                                        subtext("Show as")
                                        swapView {
                                            swapping(current = { editingNow() }) { edit ->
                                                with(forms) { rendererChoices(record, if (edit) editors else viewers) }
                                            }
                                        }
                                        separator()
                                    }
                                    shownWhen { canDelete() }.danger.button {
                                        text("Delete")
                                        onClick {
                                            // Left open, the menu stays behind the dialog.
                                            context.currentPopover?.close()
                                            val name = mc.serializer.titleOf(item.published())
                                            confirmDanger(
                                                "Delete ${mc.serializer.displayName}",
                                                "Delete ${name.ifBlank { "this ${mc.serializer.displayName}" }}?  This can't be undone.",
                                                "Delete"
                                            ) {
                                                val actualId = DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
                                                mc.ref(actualId).delete()
                                                toast {
                                                    row {
                                                        centered.icon(Icon.deleteForever, "Deleted")
                                                        centered.text("${mc.serializer.displayName} deleted.")
                                                    }
                                                }
                                                // Not goBack(): there may be nothing to go back to after a deep link.
                                                closePane?.invoke() ?: pageNavigator.replace(CollectionAdminPage(collectionName))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        liveControls(collectionName, live, mc)
                        closePane?.let { close ->
                            link {
                                icon(Icon.externalLink.resize(1.rem), "Open full page")
                                to = { DetailAdminPage(collectionName, itemId) }
                            }
                            button {
                                icon(Icon.close.resize(1.rem), "Close")
                                onClick { close() }
                            }
                        }
                    }
                }
                val chosenViewer = forms.chosen(record)
                val chosenEditor = forms.chosenEditor(record)
                val shown = remember { editingNow() to (if (editingNow()) chosenEditor() else chosenViewer()).id }
                sizeConstraints(maxWidth = FORM_MAX_WIDTH).swapView {
                    swapping(current = { shown() }) { (edit, _) ->
                        if (edit) editor(forms, mc, record, item)
                        else forms.view(record, item)()
                    }
                }
            }
        }
        // Read alone, so choosing how a section is shown doesn't rebuild them all.
        val inlineRelatedUpTo = remember { adminSettings().inlineRelatedUpTo }
        // Below the record rather than beside it: a related table needs the width.
        shownWhen { exists() }.col {
            reactive {
                clearChildren()
                val forms = adminFormModule()
                val server = adminServer()
                val inlineUpTo = inlineRelatedUpTo()
                val mc = mc()
                val id = DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
                val related = mutableListOf<RelatedRecords>()
                for (relation in forms.reverseRelations(mc.serializer.descriptor.serialName)) {
                    val typeName = relation.type.serializer.descriptor.serialName
                    val collection = server.models.entries.find { it.value.serializer.descriptor.serialName == typeName }?.key
                        ?: continue
                    val allowed = permissionsOf(collection)
                    if (allowed.read == Condition.Never) continue
                    relation as ReverseRelation<UnknownModel, UnknownId>
                    related += RelatedRecords(
                        relation,
                        collection,
                        count = relation.type.cache().count(relation.condition(id)),
                        canAdd = allowed.create != Condition.Never,
                    )
                }
                related.forEach { relatedRecords(it, id, inlineUpTo) }
                shownWhen { related.any { it.count() == 0 } }.padded.rowWrapping {
                    centered.subtext("None yet:")
                    for (empty in related) {
                        val isEmpty = remember { empty.count() == 0 }
                        if (empty.canAdd) shownWhen { isEmpty() }.button {
                            row {
                                centered.icon(Icon.add.resize(1.rem), "Add")
                                centered.text(empty.relation.name)
                            }
                            onClick { addRelatedDialog(empty.relation, id) }
                        } else centered.shownWhen { isEmpty() }.subtext(empty.relation.name)
                    }
                }
            }
        }
    }

    /** The record's form, with Cancel (discards) and Save (back to reading once saved). */
    private fun ViewWriter.editor(forms: FormModule, mc: ModelCache<UnknownModel, UnknownId>, record: RenderContext<UnknownModel>, item: ValidatedDraft<UnknownModel>) = col {
        val submitAttempted = context.submitAttempted
        val notSaved = notSavedSummary(item)
        forms.form(record, item)()
        // As JSON the ID can be typed over even where it may not be edited, which Save then refuses.
        val recreates = remember { forms.savedIdsEditable && item.published()._id != item()._id }
        atEnd.rowWrapping {
            button {
                text("Cancel")
                onClick {
                    item.cancel()
                    submitAttempted.value = false
                    editing.value = false
                }
            }
            shownWhen { recreates() }.danger.button {
                text("Re-create and Delete")
                onClick {
                    submitAttempted.value = true
                    if (item.issues.awaitOnce().isNotEmpty()) return@onClick
                    confirmDanger("Re-create and Delete", "Are you sure you want to recreate this item with a new ID and then delete the old one?  This DOES COUNT as a creation followed by a deletion.") {
                        val actualId = DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
                        val newId = mc.insert(item())._id
                        mc.ref(actualId).delete()
                        item.cancel()
                        context.toast("Your changes have been saved")
                        pageNavigator.replace(DetailAdminPage(collectionName, DefaultUriFormat.encodeToString(mc.serializer._id().serializer, newId)))
                    }
                }
            }
            shownWhen { !recreates() }.important.button {
                text("Save changes")
                onClick {
                    submitAttempted.value = true
                    if (item.issues.awaitOnce().isNotEmpty()) {
                        notSaved.scrollIntoView(horizontal = null, vertical = Align.Start)
                        return@onClick
                    }
                    if (item.changesMade.awaitOnce()) {
                        item.publish()
                        context.toast("Your changes have been saved")
                    }
                    submitAttempted.value = false
                    editing.value = false
                }
            }
        }
    }

    /** The records of [collection] pointing at the shown one through [relation], and whether the user may create more. */
    private class RelatedRecords(
        val relation: ReverseRelation<UnknownModel, UnknownId>,
        val collection: String,
        val count: Reactive<Int>,
        val canAdd: Boolean,
    )

    /**
     * A table of the [related] records when there are at most [inlineUpTo], otherwise a link to them in their list;
     * with "Add" when the user may create them.  Nothing when there are none.  The table's columns can be changed, and
     * stay changed for every record's table of these.
     */
    @OptIn(ExperimentalKiteUi::class)
    private fun ViewWriter.relatedRecords(related: RelatedRecords, id: UnknownId, inlineUpTo: Int) {
        val relation = related.relation
        val collection = related.collection
        val referencingField = relation.field.fields.map { it.name }
        val columnsKey = "$collection.${referencingField.joinToString(".")}"
        val storedColumns = adminSettings.lens(
            get = { it.relatedColumns[columnsKey] },
            modify = { settings, chosen ->
                settings.copy(relatedColumns = if (chosen == null) settings.relatedColumns - columnsKey else settings.relatedColumns + (columnsKey to chosen))
            },
        )
        fun listPage(columns: String?) = CollectionAdminPage(collection).apply {
            conditionString.value = DefaultJson.encodeToString(ConditionSerializer(relation.type.serializer), relation.condition(id))
            columnsString.value = columns
        }
        shownWhen { related.count() > 0 }.col {
            reactive {
                clearChildren()
                val count = related.count()
                val add: ViewWriter.() -> Unit = {
                    if (related.canAdd) centered.button {
                        row {
                            centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add")
                            centered.text("Add")
                        }
                        onClick { addRelatedDialog(relation, id) }
                    }
                }
                when {
                    count == 0 -> {}
                    count <= inlineUpTo -> card.col {
                        val forms = adminFormModule()
                        val type = relation.type.serializer
                        val section = RenderContext(
                            ListSerializer(type),
                            place = Place.Section,
                            route = "collections/$collectionName/detail/{itemId}#${referencingField.joinToString(".")}",
                        )
                        row {
                            centered.expanding.h4("${relation.name} ($count)")
                            with(forms) { centered.rendererMenu(section, forms.options(section)) }
                            centered.link {
                                icon(Icon.externalLink.resize(1.rem), "Open full list")
                                ::to { storedColumns().let { columns -> { listPage(columns) } } }
                            }
                            add()
                        }
                        val idSerializer = adminServer().models.getValue(collection).vidserializer
                        val records = relation.type.cache().query(Query(relation.condition(id), orderBy = type.naturalSort(), limit = inlineUpTo))
                        val chosen = forms.chosen(section)
                        val columns = storedColumns.lensJson(ListSerializer(ColumnInfo.serializer(type))) {
                            type.defaultColumns().filter { it.fields.map { it.name } != referencingField }.map { ColumnInfo(it) }
                        }
                        swapView {
                            swapping(current = { chosen().id == TableViewRenderer.id }) { isTable ->
                                // The library's table can't link its rows, so the table is drawn here.
                                if (isTable) scrollingHorizontally.frame {
                                    val tableColumns = forms.editableColumns(type, columns)
                                    // Unlike a windowed table, a plain one cuts off columns wider than it.
                                    dynamicSizeConstraints {
                                        val widths = tableColumns().mapNotNull { (it.sizing as? TableColumn.Sizing.Fixed)?.width }
                                        val stacked = AppState.windowInfo().width <= 40.rem
                                        SizeConstraints(minWidth = if (stacked) null else widths.fold(0.px) { a, b -> a + b })
                                    }.table(
                                        data = records,
                                        columns = tableColumns,
                                        rowContainer = linkTo { DetailAdminPage(collection, DefaultUriFormat.encodeToString(idSerializer, it._id)) },
                                    )
                                }
                                else forms.view(section, records)()
                            }
                        }
                    }
                    else -> card.row {
                        centered.expanding.link {
                            row {
                                centered.text("${relation.name} ($count)")
                                centered.icon(Icon.chevronRight.copy(width = 1.rem, height = 1.rem), "Show in list")
                            }
                            ::to { storedColumns().let { columns -> { listPage(columns) } } }
                        }
                        add()
                    }
                }
            }
        }
    }

    /** The new-record form for [relation]'s type in a dialog, pointing at record [id] through [relation]'s field, which it shows read-only. */
    private fun ViewWriter.addRelatedDialog(relation: ReverseRelation<UnknownModel, UnknownId>, id: UnknownId) = dialog { close ->
        scrolling.col {
            val submitAttempted = Signal(false)
            context.submitAttempted = submitAttempted
            val type = relation.type.serializer
            val mc = relation.type.cache()
            val item = newItem(Constant(mc)) { relation.condition(id) }
            val referencingField = relation.field.fields.map { it.name }
            h3("New ${type.displayName}")
            col {
                reactive {
                    clearChildren()
                    with(adminFormModuleCreate()) {
                        fieldView(item as Reactive<UnknownModel>, relation.field)
                        fieldsForm(item, *defaultFields(type).filter { it.fields.map { it.name } != referencingField }.toTypedArray())
                    }
                }
            }
            shownWhen { submitAttempted() && item.issues().isNotEmpty() }.themed(ErrorSemantic).text {
                ::content { item.issues().joinToString("\n") { it.description } }
            }
            atEnd.row {
                button {
                    text("Cancel")
                    onClick { close() }
                }
                important.button {
                    text("Add ${type.displayName}")
                    onClick {
                        submitAttempted.value = true
                        if (item.issues.awaitOnce().isNotEmpty()) return@onClick
                        mc.insert(item())
                        context.toast("${type.displayName} created")
                        close()
                    }
                }
            }
        }
    }
}

/** A record read on its page: its fields, but not the ID, which the heading has a copy button for, and shows unless it is a UUID. */
internal object RecordPage : ViewRenderer<Any?> {
    override val id = RendererId("record-page")
    override val name = "Fields"
    override val intent = "Shows each field, in rows, leaving out the ID, which the heading handles."

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        fieldsView(value, *module.defaultFields(context.serializer).filter { it.name != "_id" }.toTypedArray(), enclosing = context.enclosing)
    }
}
