//
// CODE REVIEW SUMMARY
// ===================
// DetailAdminPage is the item edit screen for a single record in a collection.
// Features: form editing, delete, cancel changes, save, and related records panel.
//
// IMPROVEMENT SUGGESTIONS:
//
// 1. FORCE UNWRAP (Line 107): `mc.insert(newItem)()!!._id` will crash if insert fails.
//    Should handle null/error gracefully with user feedback.
//
// 2. ERROR HANDLING: No try-catch around delete/save operations. Network errors
//    or validation failures should show user-friendly messages.
//
// 3. MAGIC NUMBER (Line 62): `100.rem` for rowCollapsingToColumn is hardcoded.
//    Consider extracting to a constant.
//
// 4. DELETE CONFIRMATION (Line 73): "Are you sure?" is generic. Consider showing
//    the item ID or name to confirm what's being deleted.
//
// 6. LOADING STATE: No loading indicator while fetching item data or saving.
//
// 7. MISSING KDOC: No documentation on the page's purpose or the Draft pattern.
//
// 8. ID DISPLAY: No display of the current item's ID for reference. Users may
//    need to know the ID for API calls or debugging.
//
// 9. NAVIGATION AFTER DELETE (Line 84): Goes back, but what if user came directly
//    to this page? Should have fallback to collection page.
//
package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.QueryParameter
import com.lightningkite.kiteui.Routable
import com.lightningkite.kiteui.forms.ColumnInfo
import com.lightningkite.kiteui.forms.ReverseRelation
import com.lightningkite.kiteui.forms.defaultColumns
import com.lightningkite.kiteui.forms.defaultTitleFields
import com.lightningkite.kiteui.forms.displayName
import com.lightningkite.kiteui.forms.field
import com.lightningkite.kiteui.forms.fields
import com.lightningkite.kiteui.forms.labeledForm
import com.lightningkite.kiteui.forms.pluralize
import com.lightningkite.kiteui.forms.reverseRelations
import com.lightningkite.kiteui.forms.tableColumn
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.MediaQuery
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.*
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.l2.dialog
import com.lightningkite.kiteui.views.l2.linkTo
import com.lightningkite.kiteui.views.l2.table
import com.lightningkite.kiteui.views.l2.toast
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.kiteui.models.ErrorSemantic
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ConditionSerializer
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.Query
import com.lightningkite.services.database._id
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.lightningserver.db.RefreshPolicy
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.extensions.notNull
import com.lightningkite.services.database.default
import com.lightningkite.services.database.optics.fields

/** At least this wide, the detail page puts actions in a sidebar; narrower, in a menu. */
private val SIDEBAR_BREAKPOINT = 100.rem

@Routable("collections/{collectionName}/detail/{itemId}")
class DetailAdminPage(val collectionName: String, val itemId: String) : Page {
    @QueryParameter("live")
    val live: Signal<Boolean> = Signal(false)

    // by Claude - added null safety for missing collections
    private val mcOrNull = remember { adminServer().models[collectionName]?.cache(adminAuthentication()) as? ModelCache<UnknownModel, UnknownId> }
    private val mc = remember { mcOrNull()!! }

    override val title: Reactive<String> = remember {
        val type = itemTypeTitle(collectionName)
        val mc = mcOrNull() ?: return@remember type
        val item = mc.ref(DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId))() ?: return@remember type
        val name = mc.serializer.defaultTitleFields().joinToString(" ") { it.get(item).toString() }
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
        val submitAttempted = context.submitAttempted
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
        val permissions = remember {
            loadedPermissions()[collectionName] as? ModelPermissions<UnknownModel> ?: ModelPermissions()
        }
        val hasActions = remember { adminServer().itemActions[collectionName].orEmpty().isNotEmpty() }
        rowCollapsingToColumn(SIDEBAR_BREAKPOINT) {
            space { reactive { item() } }
            weight(2f).col {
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
                        labeledForm(forms, mc.serializer, item, "Edit ${mc.serializer.displayName}")
                        shownWhen { submitAttempted() && item.issues().isNotEmpty() }.themed(ErrorSemantic).text {
                            ::content { item.issues().joinToString("\n") { it.description } }
                        }
                        atEnd.rowWrapping {
                            liveControls(collectionName, live, mc)
                            shownForQuery(MediaQuery.MaxWidth(SIDEBAR_BREAKPOINT)).frame {
                                shownWhen { hasActions() }.menuButton {
                                    icon(Icon.moreVert, "Actions")
                                    requireClick = true
                                    opensMenu {
                                        col {
                                            subtext("Actions")
                                            itemActionButtons(collectionName, itemId)
                                        }
                                    }
                                }
                            }
                            shownWhen { permissions().delete(item.published()) }.danger.button {
                                text("Delete")
                                onClick {
                                    val name = mc.serializer.defaultTitleFields().joinToString(" ") { it.get(item.published()).toString() }
                                    confirmDanger(
                                        "Delete ${mc.serializer.displayName}",
                                        "Delete ${name.ifBlank { "this ${mc.serializer.displayName}" }}?  This can't be undone.",
                                        "Delete"
                                    ) {
                                        val mc = mc()
                                        val actualId =
                                            DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
                                        mc.ref(actualId).delete()
                                        toast {
                                            row {
                                                centered.icon(Icon.deleteForever, "Deleted")
                                                centered.text("${mc.serializer.displayName} deleted.")
                                            }
                                        }
                                        // Not goBack(): there may be nothing to go back to after a deep link.
                                        pageNavigator.replace(CollectionAdminPage(collectionName))
                                    }
                                }
                            }
                            card.button {
                                text("Cancel")
                                ::enabled { item.changesMade() }
                                onClick {
                                    confirmDanger("Cancel Changes", "Are you sure you want to undo your local changes?") {
                                        item set item.published()
                                    }
                                }
                            }
                            shownWhen { item.published()._id != item()._id }.danger.button {
                                text("Re-create and Delete")
                                ::enabled { item.changesMade() }
                                onClick {
                                    submitAttempted.value = true
                                    if (item.issues.awaitOnce().isNotEmpty()) return@onClick
                                    confirmDanger("Re-create and Delete", "Are you sure you want to recreate this item with a new ID and then delete the old one?  This DOES COUNT as a creation followed by a deletion.") {
                                        val mc = mc()
                                        val actualId =
                                            DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
                                        val newItem = item()
                                        val newId = mc.insert(newItem)._id
                                        mc.ref(actualId).delete()
                                        toast {
                                            row {
                                                centered.icon(Icon.done, "Done")
                                                centered.text("Your changes have been saved")
                                            }
                                        }
                                        pageNavigator.replace(DetailAdminPage(collectionName, DefaultUriFormat.encodeToString(mc.serializer._id().serializer, newId)))
                                    }
                                }
                            }
                            shownWhen { item.published()._id == item()._id && permissions().update(item.published()) }.important.button {
                                text("Save")
                                ::enabled { item.changesMade() }
                                onClick {
                                    submitAttempted.value = true
                                    if (item.issues.awaitOnce().isNotEmpty()) return@onClick
                                    item.publish()
                                    toast {
                                        row {
                                            centered.icon(Icon.done, "Done")
                                            centered.text("Your changes have been saved")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Below the form rather than in the sidebar: a related table needs the width, and the sidebar only
                // appears on very wide screens anyway.
                shownWhen { exists() }.col {
                    reactive {
                        clearChildren()
                        val forms = adminFormModule()
                        val server = adminServer()
                        val permissions = loadedPermissions()
                        val inlineUpTo = adminSettings().inlineRelatedUpTo
                        val mc = mc()
                        val id = DefaultUriFormat.decodeFromString(mc.serializer._id().serializer, itemId)
                        for (relation in forms.reverseRelations(mc.serializer.descriptor.serialName)) {
                            val typeName = relation.type.serializer.descriptor.serialName
                            val collection = server.models.entries.find { it.value.serializer.descriptor.serialName == typeName }?.key
                                ?: continue
                            val allowed = permissions[collection]
                            if (allowed?.read == Condition.Never) continue
                            relatedRecords(
                                relation as ReverseRelation<UnknownModel, UnknownId>,
                                collection,
                                id,
                                inlineUpTo,
                                canAdd = allowed?.create != Condition.Never,
                            )
                        }
                    }
                }
            }
            // Wide: a sidebar beside the form.  Narrow: the same actions in the form's ⋮ menu.
            // (Nested because an element takes only one of shownWhen/shownForQuery.)
            atTop.weight(1f).shownWhen { exists() && hasActions() }.col {
                shownForQuery(MediaQuery.MinWidth(SIDEBAR_BREAKPOINT)).col {
                    itemActionsCard(collectionName, itemId)
                }
            }
        }
    }

    /**
     * The records of [collection] pointing at this one through [relation]: a table of them when there are at most
     * [inlineUpTo], otherwise a link to them in their list; with "Add" when the user may create them.
     */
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
                    count == 0 -> padded.row {
                        centered.expanding.subtext("${relation.name}: none")
                        add()
                    }
                    count <= inlineUpTo -> card.col {
                        row {
                            centered.expanding.h4("${relation.name} ($count)")
                            add()
                        }
                        val idSerializer = adminServer().models.getValue(collection).vidserializer
                        val forms = adminFormModule()
                        val referencingField = relation.field.fields.map { it.name }
                        table(
                            data = relation.type.cache().query(Query(relation.condition(id), limit = inlineUpTo)),
                            columns = Constant(
                                relation.type.serializer.defaultColumns()
                                    .filter { it.fields.map { it.name } != referencingField }
                                    .map { ColumnInfo(it, forms).tableColumn(forms) }
                            ),
                            rowContainer = linkTo { DetailAdminPage(collection, DefaultUriFormat.encodeToString(idSerializer, it._id)) },
                        )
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
                        field(item as Reactive<UnknownModel>, relation.field)
                        fields(item, defaultFields(type).filter { it.fields.map { it.name } != referencingField })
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
                    text("Create")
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
