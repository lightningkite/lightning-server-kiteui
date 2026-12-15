@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.lightningserver.admin

import com.lightningkite.kiteui.forms.ColumnInfo
import com.lightningkite.kiteui.forms.defaultColumns
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.reactive.PersistentProperty
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.SortPartSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * A collection list saved under a name: its query parameters as [CollectionAdminPage] holds them, null being the page's
 * default.
 */
@Serializable
data class SavedView(
    val name: String,
    val collection: String,
    val condition: String? = null,
    val sort: String? = null,
    val columns: String? = null,
    val search: String = "",
    val pinned: Boolean = false,
) {
    /** Whether this is the same list as [other], whatever either is called or whether it is pinned. */
    fun showsSameAs(other: SavedView): Boolean =
        collection == other.collection && condition == other.condition && sort == other.sort && columns == other.columns && search == other.search

    /**
     * Why this view can't be opened against [serializer], the collection's current model (null when the collection is
     * gone); null when it can.  Its parameters are decoded rather than trusted, because the page silently falls back to
     * its defaults for one it can't read.
     */
    fun problem(serializer: KSerializer<UnknownModel>?): String? {
        if (serializer == null) return "The collection $collection no longer exists."
        fun <T> decodes(string: String?, into: KSerializer<T>): Boolean =
            string == null || runCatching { DefaultJson.decodeFromString(into, string) }.isSuccess
        return when {
            !decodes(condition, Condition.serializer(serializer)) -> "Its filter no longer fits the $collection fields."
            !decodes(sort, ListSerializer(SortPartSerializer(serializer))) -> "Its sort no longer fits the $collection fields."
            !decodes(columns, ListSerializer(ColumnInfo.serializer(serializer))) -> "Its columns no longer fit the $collection fields."
            else -> null
        }
    }

    /** The records this view lists, as [CollectionAdminPage] queries them; throws when [problem] isn't null. */
    fun matching(serializer: KSerializer<UnknownModel>): Condition<UnknownModel> {
        val filter = condition?.let { DefaultJson.decodeFromString(Condition.serializer(serializer), it) } ?: Condition.Always
        val searched = columns?.let { DefaultJson.decodeFromString(ListSerializer(ColumnInfo.serializer(serializer)), it).map { it.path } }
            ?: serializer.defaultColumns()
        return listCondition(filter, search, searched)
    }
}

/** Saved views by server URL, so two servers don't share them.  Kept in this browser only. */
private val savedViewsByServer = PersistentProperty<Map<String, List<SavedView>>>("savedViews", mapOf())

/** This server's saved views. */
val savedViews: Reactive<List<SavedView>> = remember { savedViewsByServer()[serverUrl()].orEmpty() }

fun changeSavedViews(change: (List<SavedView>) -> List<SavedView>) {
    val url = serverUrl.value
    savedViewsByServer.value += url to change(savedViewsByServer.value[url].orEmpty())
}

/** [SavedView.problem], warning on the console the first time it finds one. */
@Suppress("UNCHECKED_CAST")
fun SavedView.problemWarned(serializer: KSerializer<*>?): String? {
    val problem = problem(serializer as KSerializer<UnknownModel>?) ?: return null
    if (warnedViews.add(this)) println("WARN: The saved view \"$name\" can't be opened, so it is shown disabled. $problem")
    return problem
}

private val warnedViews = HashSet<SavedView>()
