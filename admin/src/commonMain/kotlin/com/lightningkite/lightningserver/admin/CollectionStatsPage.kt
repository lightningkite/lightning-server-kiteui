package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.QueryParameter
import com.lightningkite.kiteui.Routable
import com.lightningkite.kiteui.forms.displayName
import com.lightningkite.kiteui.forms.pluralize
import com.lightningkite.kiteui.forms.FormModule
import com.lightningkite.kiteui.forms.form
import com.lightningkite.kiteui.forms.view
import com.lightningkite.kiteui.models.*
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.l2.children
import com.lightningkite.kiteui.views.l2.field
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.l2.LabelGapSemantic
import com.lightningkite.kiteui.views.l2.LabelSemantic
import com.lightningkite.kiteui.views.themed
import com.lightningkite.services.database.*
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.*
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.services.data.StringArrayFormat
import com.lightningkite.services.database.*
import com.lightningkite.kiteui.forms.Annotations
import com.lightningkite.kiteui.forms.RenderContext
import com.lightningkite.kiteui.forms.readSerializer
import com.lightningkite.kiteui.forms.parts
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlin.math.roundToInt
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlin.time.Duration.Companion.milliseconds

@Routable("collections/{collectionName}/stats")
class CollectionStatsPage(val collectionName: String) : Page {
    override val title: Reactive<String> = remember { "${itemTypeTitle(collectionName)} Statistics" }

    @QueryParameter("condition")
    val conditionString: Signal<String?> = Signal(null)

    @QueryParameter("groupBy")
    val groupByString: Signal<String?> = Signal(null)

    @QueryParameter("aggregate")
    val aggregateString: Signal<String?> = Signal(null)

    @QueryParameter("aggregationType")
    val aggregationType: Signal<Aggregate> = Signal(Aggregate.Sum)

    val mc = remember {
        adminServer().models[collectionName]?.cache(adminAuthentication())!!
                as ModelCache<UnknownModel, UnknownId>
    }

    override fun ElementWriter.CanAddTheme.render() {
        col {
            reactive<Unit> {
                clearChildren()
                val mc = mc()
                val forms = adminFormModule()
                renderContents(mc, forms)
            }
        }
    }

    private fun KSerializer<*>.isAggregatable() = when(this.descriptor.serialName) {
        Byte.serializer().descriptor.serialName,
        Short.serializer().descriptor.serialName,
        Int.serializer().descriptor.serialName,
        Long.serializer().descriptor.serialName,
        UByte.serializer().descriptor.serialName,
        UShort.serializer().descriptor.serialName,
        UInt.serializer().descriptor.serialName,
        ULong.serializer().descriptor.serialName,
        Float.serializer().descriptor.serialName,
        Double.serializer().descriptor.serialName,
             -> true
        else -> false
    }
    // A value class is a typed ID or a wrapped primitive, which the server groups by like the value inside.
    private fun KSerializer<*>.isGroupable() = descriptor.isInline || descriptor.kind.let { it is PrimitiveKind || it == SerialKind.ENUM }

    private fun AnyOptic<*>.isStatusOrBoolean(): Boolean {
        val field = properties.last()
        return field.serializableAnnotations.any { it.fqn == Annotations.Status } ||
            (field.serializer.nullElement() ?: field.serializer).descriptor.kind == PrimitiveKind.BOOLEAN
    }

    fun toPath(serializer: KSerializer<UnknownModel>, list: List<Field<*, *>>): Optic<UnknownModel, *> {
        @Suppress("UNCHECKED_CAST")
        var out: Optic<UnknownModel, Any?> = IdentityLens(serializer) as Optic<UnknownModel, Any?>
        var lastNullable = false
        for (prop in list) {
            if (lastNullable) {
                @Suppress("UNCHECKED_CAST")
                out = NotNullOptic(out) + prop as Field<Any, Any?>
            } else {
                @Suppress("UNCHECKED_CAST")
                out = (out as Optic<UnknownModel, Any>) + prop as Field<Any, Any?>
            }
            lastNullable = prop.serializer.descriptor.isNullable
        }
        return out
    }

    private fun RowOrCol.renderContents(mc: ModelCache<UnknownModel, UnknownId>, forms: FormModule) {
        val condition = conditionWritable(mc)
        val aggregateProperty = aggregateWritable(mc)
        val groupBy = groupByWritable(mc)

        link {
            ::to {
                val condition = conditionString()
                ;{ CollectionAdminPage(collectionName).also { it.conditionString.value = condition } }
            }
            row {
                centered.icon(Icon.arrowBack.resize(1.rem), "Back")
                centered.text("Back to list")
            }
        }
        row {
            menuButton {
                dynamicTheme { if (condition() != Condition.Always) SelectedSemantic else null }
                centered.icon(Icon.filterList, "Filter")
                requireClick = true
                opensMenu {
                    form(forms, Condition.serializer(mc.serializer), condition)
                }
            }
            weight(1f).field("Group By") {
                select {
                    val candidates = mc.serializer.fields!!.flatMap {
                        it.serializer.takeUnless { s -> s.isGroupable() }?.fields?.map { it2 ->
                            toPath(mc.serializer, listOf(it, it2))
                        } ?: listOf(toPath(mc.serializer, listOf(it)))
                    }.filter { it.serializer.isGroupable() }
                        .sortedBy { !it.isStatusOrBoolean() }
                    val offered = remember { listOf(null) + candidates.filter { loadedPermissions()[collectionName]?.getOrNull().countsAllRowsOf(it) } }
                    bind(groupBy, offered, { it?.properties?.joinToString(" ") { it.displayName } ?: "N/A" })
                }
            }
            weight(1f).field("Aggregate") {
                select {
                    val candidates = mc.serializer.fields!!.flatMap {
                        it.serializer.fields?.map { it2 ->
                            toPath(mc.serializer, listOf(it, it2))
                        } ?: listOf(toPath(mc.serializer, listOf(it)))
                    }.filter { it.serializer.isAggregatable() }
                    val offered = remember { listOf(null) + candidates.filter { loadedPermissions()[collectionName]?.getOrNull().countsAllRowsOf(it) } }
                    bind(aggregateProperty, offered, { it?.properties?.joinToString(" ") { it.displayName } ?: "N/A" })
                }
            }
            weight(1f).shownWhen { aggregateProperty() != null }.col {
                themeChoice += LabelGapSemantic
                themed(LabelSemantic).text("Aggregation")
                form(forms, Aggregate.serializer(), aggregationType)
            }
        }
        expanding.swapView {
            swapping(
                current = { groupBy() to aggregateProperty() },
                views = { (groupBy, aggregateProperty) ->
                    when {
                        groupBy == null -> frame {
                            centered.text("Select something to group by.")
                        }

                        aggregateProperty == null -> {
                            val groups = rememberSuspending {
                                val counts = mc.uncached.groupCount2(GroupCountQuery(condition = condition(), groupBy = groupBy))
                                labelled(forms, path(groupBy), counts).sortedByDescending { it.value }
                            }
                            val total = remember { groups().sumOf { it.value } }
                            val maxCount = remember { groups().maxOfOrNull { it.value }?.coerceAtLeast(1)?.toFloat() ?: 1f }
                            col {
                                subtext { ::content { "${mc.serializer.counted(total())} in all" } }
                                expanding.themed(ListSemantic).recyclerView {
                                    children(groups, id = { it.key }) { group ->
                                        card.link {
                                            ::to { listPage(mc, condition(), groupBy, group().key) }
                                            // A thin bar per group, scaled to the largest, so groups compare at a glance.
                                            col {
                                                row {
                                                    centered.expanding.text { ::content { group().label } }
                                                    centered.text { ::content { "${mc.serializer.counted(group().value)} · ${percentOf(group().value, total())}" } }
                                                }
                                                progressBar { ::ratio { group().value.toFloat() / maxCount() } }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            val aggregation = rememberSuspending {
                                val values = mc.uncached.groupAggregate2(
                                    GroupAggregateQuery(
                                        aggregate = aggregationType(),
                                        condition(),
                                        groupBy,
                                        @Suppress("UNCHECKED_CAST")
                                        (aggregateProperty as Optic<HasId<UnknownId>, out Number?>)
                                    )
                                )
                                labelled(forms, path(groupBy), values).sortedByDescending { it.value }
                            }
                            themed(ListSemantic).recyclerView {
                                children(aggregation, id = { it.key }) { group ->
                                    card.link {
                                        ::to { listPage(mc, condition(), groupBy, group().key) }
                                        row {
                                            centered.expanding.text { ::content { group().label } }
                                            centered.text {
                                                ::content {
                                                    if (aggregateProperty.properties.lastOrNull()?.name?.contains("millisecond", true) == true) {
                                                        group().value?.milliseconds.toString()
                                                    } else {
                                                        "${group().value}"
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            )
        }
    }

    /** One group: its key, the text a person reads for it ("Not set" for none), and its count or aggregate. */
    private class Group<V>(val key: Any?, val label: String, val value: V)

    @Suppress("UNCHECKED_CAST")
    private fun path(groupBy: AnyOptic<UnknownModel>) = groupBy as Optic<UnknownModel, Any?>

    /** Each of the server's groups with its key read back and labelled as an export would word it: a reference by its title, an enum by its display name. */
    private suspend fun <V> labelled(forms: FormModule, groupBy: Optic<UnknownModel, Any?>, byKey: Map<String, V>): List<Group<V>> {
        val context = RenderContext(groupBy.readSerializer, groupBy.properties.last().serializableAnnotations)
        val renderer = forms.select(context)
        // Concurrent, so reference titles are looked up together.
        return coroutineScope {
            byKey.map { (key, value) ->
                async {
                    val parsed = parseKey(key, groupBy.readSerializer)
                    Group(parsed, renderer.exportText(context, parsed, forms).ifBlank { "Not set" }, value)
                }
            }.awaitAll()
        }
    }

    /** The list of the records in the group [key] of [groupBy], within [condition]. */
    private fun listPage(mc: ModelCache<UnknownModel, UnknownId>, condition: Condition<UnknownModel>, groupBy: AnyOptic<UnknownModel>, key: Any?): () -> Page {
        val narrowed = drillDownCondition(condition, path(groupBy), key)
        return {
            CollectionAdminPage(collectionName).also {
                it.conditionString.value = DefaultJson.encodeToString(Condition.serializer(mc.serializer), narrowed)
            }
        }
    }

    private fun <T> parseKey(
        key: String,
        ser: KSerializer<T>
    ): T {
//        println("Parsing $key as a ${ser.descriptor.serialName}")
        return try {
            DefaultJson.decodeFromString(ser, key)
        } catch (e: Exception) {
            @Suppress("UNCHECKED_CAST")
            if (ser.descriptor.isNullable && key == "null") null as T
            else if (ser.descriptor.kind == PrimitiveKind.STRING)
                StringArrayFormat(DefaultJson.serializersModule).decodeFromString(ser.nullElement() ?: ser, key) as T
            else throw e
        }
    }

    private fun aggregateWritable(mc: ModelCache<UnknownModel, UnknownId>) =
        aggregateString.lensJsonNullable(AnyOptic.serializer(mc.serializer).nullable)

    private fun groupByWritable(mc: ModelCache<UnknownModel, UnknownId>) =
        groupByString.lensJsonNullable(AnyOptic.serializer(mc.serializer).nullable)

    private fun conditionWritable(mc: ModelCache<UnknownModel, UnknownId>) =
        conditionString.lensJson(Condition.serializer(mc.serializer)) { Condition.Always }
}

/**
 * [condition] narrowed to the records whose [groupBy] is [key], or isn't set for a null [key].  The narrowing is its own
 * part, shaped as the simple filter editor writes it, so the list shows it as a filter that can be edited or removed.
 */
@Suppress("UNCHECKED_CAST")
fun <T> drillDownCondition(condition: Condition<T>, groupBy: Optic<T, Any?>, key: Any?): Condition<T> {
    val group = when {
        key == null -> groupBy.mapCondition(Condition.Equal(null))
        groupBy.serializer.descriptor.isNullable -> (NotNullOptic(groupBy) as Optic<T, Any?>).mapCondition(Condition.Equal(key))
        else -> groupBy.mapCondition(Condition.Equal(key))
    }
    return Condition.And(condition.parts() + group)
}

/**
 * Whether grouping or aggregating by [path] counts every row: the server leaves out the rows a field is masked on, so a
 * total over a field masked on some rows would quietly miss them.  False when the permissions aren't known.
 */
fun ModelPermissions<UnknownModel>?.countsAllRowsOf(path: AnyOptic<UnknownModel>): Boolean =
    this?.readMask?.invoke(path) == Condition.Always

/** [count]'s share of [total] as a whole percentage; "<1%" for a share too small to round up to one. */
fun percentOf(count: Int, total: Int): String {
    if (total == 0) return "0%"
    val percent = (count * 100.0 / total).roundToInt()
    return if (percent == 0 && count > 0) "<1%" else "$percent%"
}
