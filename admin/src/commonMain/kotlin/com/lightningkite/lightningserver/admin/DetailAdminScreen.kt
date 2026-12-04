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
// 5. RELATED RECORDS PANEL (Lines 134-157): Iterates through ALL models and
//    properties to find references. Could be slow with many models. Consider
//    precomputing/caching reverse relationships in schema.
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
import com.lightningkite.kiteui.forms.defaultTitleFields
import com.lightningkite.kiteui.forms.displayName
import com.lightningkite.kiteui.forms.form
import com.lightningkite.kiteui.forms.labeledForm
import com.lightningkite.kiteui.forms.pluralize
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.MediaQuery
import com.lightningkite.kiteui.models.ListSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.*
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.l2.toast
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.kiteui.models.ErrorSemantic
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ConditionSerializer
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database._id
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.lightningserver.db.RefreshPolicy
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.core.rememberSuspending
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.reactive.extensions.notNull
import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.SerializableAnnotationValue
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.default
import com.lightningkite.services.database.optics.fields

/** At least this wide, the detail page puts actions and related records in a sidebar; narrower, in a menu. */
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
        val related = remember {
            val myTypeName = mc().serializer.descriptor.serialNameFQN()
            val permissions = loadedPermissions()
            adminServer().models.entries.flatMap { model ->
                if (permissions[model.key]?.read == Condition.Never) return@flatMap listOf()
                model.value.serializer.fields.orEmpty().mapNotNull {
                    val anno =
                        it.serializableAnnotations.find { it.fqn == "com.lightningkite.services.data.References" }
                            ?: return@mapNotNull null
                    val typeName = anno.values.get("references")
                        ?.let { it as? SerializableAnnotationValue.ClassValue }?.fqn ?: return@mapNotNull null
                    if (typeName != myTypeName) return@mapNotNull null
                    val reverseName = anno.values.get("reverseName")
                        ?.let { it as? SerializableAnnotationValue.StringValue }?.value?.takeUnless { it.isEmpty() }
                    val label = reverseName ?: run {
                        if (it.displayName == mc().serializer.displayName || it.displayName == "Owner") model.value.serializer.displayName.pluralize()
                        else "${it.displayName} - ${model.value.serializer.displayName.pluralize()}"
                    }
                    Triple(model, it as Field<HasId<*>, UnknownId>, label)
                }
            }
        }
        val permissions = remember {
            loadedPermissions()[collectionName] as? ModelPermissions<UnknownModel> ?: ModelPermissions()
        }
        val hasActions = remember { adminServer().itemActions[collectionName].orEmpty().isNotEmpty() }
        val currentId = remember { item()._id }
        rowCollapsingToColumn(SIDEBAR_BREAKPOINT) {
            space { reactive { item() } }
            weight(2f).card.col {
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
                            shownWhen { hasActions() || related().isNotEmpty() }.menuButton {
                                icon(Icon.moreVert, "Actions and related records")
                                requireClick = true
                                opensMenu {
                                    col {
                                        shownWhen { hasActions() }.col {
                                            subtext("Actions")
                                            itemActionButtons(collectionName, itemId)
                                        }
                                        shownWhen { related().isNotEmpty() }.col {
                                            subtext("Related Records")
                                            relatedLinks(related, currentId)
                                        }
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
            // Other collections whose @References point at this type, each linking to the records
            // that point at this item.
            // Wide: a sidebar beside the form.  Narrow: the same things in the form's ⋮ menu.
            // (Nested because an element takes only one of shownWhen/shownForQuery.)
            atTop.weight(1f).shownWhen { exists() && (hasActions() || related().isNotEmpty()) }.col {
                shownForQuery(MediaQuery.MinWidth(SIDEBAR_BREAKPOINT)).col {
                    itemActionsCard(collectionName, itemId)
                    shownWhen { related().isNotEmpty() }.card.col {
                        h4("Related Records")
                        relatedLinks(related, currentId)
                    }
                }
            }
        }
    }

    /** Links to the records in other collections that point at the item [currentId], with counts. */
    private fun ViewWriter.relatedLinks(
        related: Reactive<List<Triple<Map.Entry<String, ExternalLightningServer.ModelInfo<*, *>>, Field<HasId<*>, UnknownId>, String>>>,
        currentId: Reactive<UnknownId>,
    ) {
        themed(ListSemantic).col {
            reactive {
                clearChildren()
                val itemId = currentId()
                for ((model, property, label) in related()) {
                    val condition = Condition.OnField(property, Condition.Equal(itemId))
                    card.link {
                        row {
                            centered.expanding.text(label)
                            centered.subtext {
                                val count = rememberSuspending {
                                    (model.value.cache(adminAuthentication()) as ModelCache<HasId<*>, *>).uncached.count(condition)
                                }
                                ::content { count().toString() }
                            }
                        }
                        to = {
                            CollectionAdminPage(model.key).apply {
                                conditionString.value = DefaultJson.encodeToString(
                                    ConditionSerializer(model.value.serializer),
                                    condition
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
