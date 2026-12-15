package com.lightningkite.lightningserver.admin

import com.lightningkite.kiteui.ExternalServices
import com.lightningkite.kiteui.QueryParameter
import com.lightningkite.kiteui.ExperimentalKiteUi
import com.lightningkite.kiteui.Routable
import com.lightningkite.kiteui.forms.ColumnInfo
import com.lightningkite.kiteui.models.Align
import com.lightningkite.kiteui.forms.TableViewRenderer
import com.lightningkite.kiteui.forms.Place
import com.lightningkite.kiteui.forms.RenderContext
import com.lightningkite.kiteui.forms.RendererId
import com.lightningkite.kiteui.forms.ViewRenderer
import com.lightningkite.kiteui.forms.rendererMenu
import com.lightningkite.kiteui.models.H2Semantic
import com.lightningkite.kiteui.models.HeaderSemantic
import kotlinx.serialization.builtins.ListSerializer
import com.lightningkite.kiteui.forms.FormModule
import com.lightningkite.kiteui.forms.ReverseRelation
import com.lightningkite.kiteui.forms.defaultColumns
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
import com.lightningkite.kiteui.forms.tableColumn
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
                rowCollapsingToColumn(48.rem) {
                    expanding.col {
                        gap = 0.25.rem
                        rowWrapping {
                            gap = 0.5.rem
                            centered.subtext(mc.serializer.displayName)
                            centered.subtext(itemId)
                            centered.unpadded.button {
                                val copied = Signal(false)
                                centered.icon { ::source { if (copied()) Icon.done.resize(1.rem) else Icon.copy.resize(1.rem) } }
                                onClick("Copy ID") {
                                    ExternalServices.setClipboardText(itemId)
                                    copied.value = true
                                }
                            }
                        }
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
                        shownWhen { adminServer().itemActions[collectionName].orEmpty().isNotEmpty() }.menuButton {
                            row {
                                centered.text("Actions")
                                centered.icon(Icon.moreVert.resize(1.rem), "Actions")
                            }
                            requireClick = true
                            opensMenu { itemActionButtons(collectionName, itemId) }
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
                        shownWhen { permissions().delete(item.published()) }.danger.button {
                            text("Delete")
                            onClick {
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
                sizeConstraints(maxWidth = FORM_MAX_WIDTH).swapView {
                    swapping(current = { editingNow() }) { edit ->
                        if (edit) editor(forms, mc, item)
                        else forms.view(RenderContext(mc.serializer, place = Place.Detail), item)()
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
                for (relation in forms.reverseRelations(mc.serializer.descriptor.serialName)) {
                    val typeName = relation.type.serializer.descriptor.serialName
                    val collection = server.models.entries.find { it.value.serializer.descriptor.serialName == typeName }?.key
                        ?: continue
                    val allowed = permissionsOf(collection)
                    if (allowed.read == Condition.Never) continue
                    relatedRecords(
                        relation as ReverseRelation<UnknownModel, UnknownId>,
                        collection,
                        id,
                        inlineUpTo,
                        canAdd = allowed.create != Condition.Never,
                    )
                }
            }
        }
    }

    /** The record's form, with Cancel (discards) and Save (back to reading once saved). */
    private fun ViewWriter.editor(forms: FormModule, mc: ModelCache<UnknownModel, UnknownId>, item: ValidatedDraft<UnknownModel>) = col {
        val submitAttempted = context.submitAttempted
        val notSaved = notSavedSummary(item)
        with(forms) { fieldsForm(item, *defaultFields(mc.serializer).toTypedArray()) }
        atEnd.rowWrapping {
            button {
                text("Cancel")
                onClick {
                    item.cancel()
                    submitAttempted.value = false
                    editing.value = false
                }
            }
            shownWhen { item.published()._id != item()._id }.danger.button {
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
            shownWhen { item.published()._id == item()._id }.important.button {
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

    /**
     * The records of [collection] pointing at this one through [relation]: a table of them when there are at most
     * [inlineUpTo], otherwise a link to them in their list; with "Add" when the user may create them.
     */
    @OptIn(ExperimentalKiteUi::class)
    private fun ViewWriter.relatedRecords(
        relation: ReverseRelation<UnknownModel, UnknownId>,
        collection: String,
        id: UnknownId,
        inlineUpTo: Int,
        canAdd: Boolean,
    ) {
        val total = relation.type.cache().count(relation.condition(id))
        col {
            reactive {
                clearChildren()
                val count = total()
                val add: ViewWriter.() -> Unit = {
                    if (canAdd) centered.button {
                        row {
                            centered.icon(Icon.add.copy(width = 1.rem, height = 1.rem), "Add")
                            centered.text("Add")
                        }
                        onClick { addRelatedDialog(relation, id) }
                    }
                }
                when {
                    // Padded as the cards are, so its text lines up with theirs.
                    count == 0 -> padded.row {
                        centered.expanding.subtext("${relation.name}: none")
                        add()
                    }
                    count <= inlineUpTo -> card.col {
                        val forms = adminFormModule()
                        val referencingField = relation.field.fields.map { it.name }
                        val type = relation.type.serializer
                        val section = RenderContext(
                            ListSerializer(type),
                            place = Place.Section,
                            route = "collections/$collectionName/detail/{itemId}#${referencingField.joinToString(".")}",
                        )
                        row {
                            centered.expanding.h4("${relation.name} ($count)")
                            with(forms) { centered.rendererMenu(section, forms.options(section)) }
                            add()
                        }
                        val idSerializer = adminServer().models.getValue(collection).vidserializer
                        val records = relation.type.cache().query(Query(relation.condition(id), orderBy = type.naturalSort(), limit = inlineUpTo))
                        val chosen = forms.chosen(section)
                        swapView {
                            swapping(current = { chosen().id == TableViewRenderer.id }) { isTable ->
                                // The library's table can't link its rows, so the table is drawn here.
                                if (isTable) table(
                                    data = records,
                                    columns = Constant(
                                        type.defaultColumns()
                                            .filter { it.fields.map { it.name } != referencingField }
                                            .map { ColumnInfo(it).tableColumn(forms) }
                                    ),
                                    rowContainer = linkTo { DetailAdminPage(collection, DefaultUriFormat.encodeToString(idSerializer, it._id)) },
                                )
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
                            to = {
                                CollectionAdminPage(collection).apply {
                                    conditionString.value = DefaultJson.encodeToString(
                                        ConditionSerializer(relation.type.serializer),
                                        relation.condition(id)
                                    )
                                }
                            }
                        }
                        add()
                    }
                }
            }
        }
    }

    /** The new-record form for [relation]'s type in a dialog, pointing at record [id] through [relation]'s field, which it shows read-only. */
    private fun ViewWriter.addRelatedDialog(relation: ReverseRelation<UnknownModel, UnknownId>, id: UnknownId) = dialog { close ->
        col {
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

/** A record read on its page: its fields, but not the ID, which the heading shows beside its copy button. */
internal object RecordPage : ViewRenderer<Any?> {
    override val id = RendererId("record-page")
    override val name = "Fields"
    override val intent = "Shows each field, in rows, leaving the ID to the heading."

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        fieldsView(value, *module.defaultFields(context.serializer).filter { it.name != "_id" }.toTypedArray(), enclosing = context.enclosing)
    }
}
