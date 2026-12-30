package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.QueryParameter
import com.lightningkite.kiteui.Routable
import com.lightningkite.kiteui.forms.displayName
import com.lightningkite.kiteui.forms.RenderContext
import com.lightningkite.kiteui.models.Align
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.l2.toast
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.kiteui.views.themed
import com.lightningkite.kiteui.models.ErrorSemantic
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.kiteui.navigation.*
import com.lightningkite.kiteui.views.Element
import com.lightningkite.kiteui.views.ElementWriter

import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.atEnd
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.important
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database._id
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.asyncReactive
import com.lightningkite.reactive.extensions.flatten
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.default
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer

@Routable("collections/{collectionName}/new-item")
class NewItemAdminPage(val collectionName: String) : Page, CanBlockBack {
    override val title: Reactive<String> = remember { "New ${itemTypeTitle(collectionName)}" }

    @QueryParameter("condition")
    val conditionString: Signal<String?> = Signal(null)

    /** Set when shown beside the list rather than as the page: leaves it, given the created record's ID, or null if cancelled. */
    var leavePane: ((createdId: String?) -> Unit)? = null

    /** Whether something was filled in that was neither created nor cancelled. */
    private var hasUnsaved: () -> Boolean = { false }

    override fun onNavigateAwayAttempt(): Boolean = !hasUnsaved()

    private val mcOrNull = remember { adminServer().models[collectionName]?.cache(adminAuthentication()) as? ModelCache<UnknownModel, UnknownId> }
    private val mc = remember { mcOrNull()!! }

    override fun ElementWriter.CanAddTheme.render() {
        context.submitAttempted = Signal(false)
        col {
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
        val item = newItem(mc) { serializer ->
            conditionString.value?.let {
                try {
                    DefaultJson.decodeFromString(Condition.serializer(serializer), it)
                } catch (e: Exception) {
                    null
                }
            } ?: Condition.Always
        }
        hasUnsaved = { false }
        // Not a Draft, which the form module takes for a saved record, with its ID and restricted fields read-only.
        launch {
            val untouched = item.awaitOnce()
            hasUnsaved = { item.state.getOrNull() != untouched }
        }
        scrolling.col {
            sizeConstraints(maxWidth = FORM_MAX_WIDTH).card.col {
                reactive {
                    clearChildren()
                    val forms = adminFormModuleCreate()
                    val mc = mc()
                    val notSaved = notSavedSummary(item)
                    forms.form(RenderContext(mc.serializer, label = "New ${mc.serializer.displayName}"), item)()
                    atEnd.rowWrapping {
                        button {
                            text("Cancel")
                            onClick {
                                hasUnsaved = { false }
                                leavePane?.invoke(null) ?: pageNavigator.replace(CollectionAdminPage(collectionName))
                            }
                        }
                        important.button {
                            text("Add ${mc.serializer.displayName}")
                            onClick {
                                submitAttempted.value = true
                                create(mc, item, notSaved)
                            }
                        }
                    }
                }
            }
        }
    }

    // Outside renderContent's `reactive` on purpose: written inside it, `awaitOnce()` and `item()` are ReactiveContext's
    // own members, which throw ReactiveLoading rather than waiting.
    private suspend fun ViewWriter.create(mc: ModelCache<UnknownModel, UnknownId>, item: MutableValidated<UnknownModel>, notSaved: Element) {
        if (item.issues.awaitOnce().isNotEmpty()) {
            notSaved.scrollIntoView(horizontal = null, vertical = Align.Start)
            return
        }
        // add() throws on failure, which is shown to the user; insert()!! crashed.
        val created = mc.insert(item())
        hasUnsaved = { false }
        context.toast("${mc.serializer.displayName} created")
        val id = UrlProperties.encodeToString(mc.serializer._id().serializer, created._id)
        leavePane?.invoke(id) ?: pageNavigator.replace(DetailAdminPage(collectionName, id))
    }
}

/** A record to fill in before it's created: the server's defaults for [mc]'s type, set to match [prefill]. */
fun CoroutineScope.newItem(
    mc: Reactive<ModelCache<UnknownModel, UnknownId>>,
    prefill: (KSerializer<UnknownModel>) -> Condition<UnknownModel>,
) = asyncReactive {
    val mc = mc()
    val condition = prefill(mc.serializer)
    Signal(
        try {
            mc.uncached.default().coerce(condition)
        } catch (e: Exception) {
            mc.serializer.default().coerce(condition)
        }
    )
}.flatten().validated()

fun <T> T.coerce(condition: Condition<T>): T = when(condition) {
    is Condition.And<T> -> condition.conditions.fold(this) { a, b -> a.coerce(b) }
    is Condition.Or<T> -> condition.conditions.fold(this) { a, b -> a.coerce(b) }
    is Condition.Equal<T> -> condition.value
    is Condition.IfNotNull<*> -> this?.coerce(condition.condition as Condition<T>) ?: this
    is Condition.CollectionAnyElements<*, *> -> {
        val element = (condition.condition as? Condition.Equal<*>)?.value
        when {
            element == null -> this
            this is Set<*> -> (this + element) as T
            this is List<*> && element !in this -> (this + element) as T
            else -> this
        }
    }
    is Condition.OnField<T, *> -> {
        val key = condition.key as Field<T, Any?>
        val sub: Any? = key.get(this).coerce(condition.condition as Condition<Any?>)
        key.setCopy(this, sub)
    }
    else -> this
}
