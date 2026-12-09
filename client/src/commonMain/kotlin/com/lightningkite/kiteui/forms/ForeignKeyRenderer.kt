@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.lensing.validation.IssueTracking
import com.lightningkite.services.database.optics.*
import com.lightningkite.services.data.IsRawString
import com.lightningkite.kiteui.models.*
import com.lightningkite.kiteui.reactive.Action
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.l2.children
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactiveSuspending
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.StructureKind
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes

/**
 * Renderer for foreign key fields annotated with @References.
 *
 * Form mode shows:
 * - Current selection (or "None")
 * - Dropdown menu with search and selection list
 * - Link to open the referenced item
 *
 * View mode shows:
 * - Link to the referenced item with its display name
 *
 * Requires the referenced type in FormModule.types.
 */
public object ForeignKeyRenderer : LegacyRenderer<Any?> {
    override val name: String = "Reference"

    private const val REFERENCES_FQN = "com.lightningkite.services.data.References"
    private const val MULTIPLE_REFERENCES_FQN = "com.lightningkite.services.data.MultipleReferences"
    public const val IS_PRIMARY_KEY_FQN: String = "com.lightningkite.kiteui.forms.IsPrimaryKey"

    private fun RenderContext<*>.getReferencesAnno(): SerializableAnnotation? =
        fieldAnnotations
            .find { it.fqn == REFERENCES_FQN || it.fqn == MULTIPLE_REFERENCES_FQN } // @References on field takes priority
            // look for @References on type
            ?: serializer.descriptor.annotations
                .asSequence()
                .mapNotNull(SerializableAnnotation::parseOrNull)
                .find { it.fqn == REFERENCES_FQN } // only @References can be applied to classes

    /** The serial name of the model this value references, by a field or typed-ID `@References`; null when none. */
    internal fun referencedTypeName(context: RenderContext<*>): String? =
        (context.getReferencesAnno()?.values?.get("references") as? SerializableAnnotationValue.ClassValue)?.fqn

    override fun priority(context: RenderContext<Any?>, module: FormModule): Float {
        // Only match if we have a @References annotation (on field or type) and the type is in module.types
        val typeName = referencedTypeName(context) ?: return -1f
        if (context.hasAnnotation(IS_PRIMARY_KEY_FQN)) return -1f
        // On a collection the reference describes each element, which the collection's renderer picks a key for.
        if (context.serializer.descriptor.kind == StructureKind.LIST) return -1f

        // Check that we can resolve this type
        if (module.typeInfo(typeName) == null) return -1f

        return 2f  // Higher priority than default object renderer
    }

    @Suppress("UNCHECKED_CAST")
    override fun form(context: RenderContext<Any?>, value: MutableReactive<Any?>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit {
        val anno = context.getReferencesAnno()!!    // checked for in priority

        val typeName = anno.values["references"]!!
            .let { it as SerializableAnnotationValue.ClassValue }.fqn

        val typeInfo = module.typeInfo(typeName)!!
            as TypeInfo<HasId<Comparable<Comparable<*>>>, Comparable<Comparable<*>>>

        return {
            fieldTheme.unpadded.row {
                gap = 0.px
                expanding.padded.menuButton {
                    requireClick = true
                    align(Align.Start, Align.Center).text {
                        reactiveSuspending {
                            content = (value() as? Comparable<Comparable<*>>)
                                ?.let { typeInfo.renderToString(it) }
                                ?: "None"
                        }
                    }

                    preferredDirection = PopoverPreferredDirection.belowLeft

                    opensMenu {
                        // Allow null selection if serializer is nullable
                        if (context.serializer.descriptor.isNullable) {
                            button {
                                text("Clear selection")
                                onClick {
                                    value set null
                                    closePopovers()
                                }
                            }
                        }

                        sizeConstraints(width = 25.rem, height = 25.rem).col {
                            val textSearch = Signal("")
                            // Build query based on text search
                            val items = remember {
                                val cache = typeInfo.cache()
                                val searchText = textSearch.debounce(500)()

                                val props = typeInfo.serializer.fields
                                val condition = if (searchText.isBlank() || props == null) {
                                    Condition.Always
                                } else {
                                    // Search in string fields
                                    val stringConditions = props.mapNotNull { prop ->
                                        val serialName = prop.serializer.let {
                                            it.nullElement() ?: it
                                        }.descriptor.serialNameFQN()

                                        when (serialName) {
                                            "kotlin.String" -> {
                                                val path = prop as Field<HasId<Comparable<Comparable<*>>>, Any?>
                                                path.mapCondition(
                                                    Condition.StringContains(searchText, true) as Condition<Any?>
                                                )
                                            }
                                            in IsRawString.serialNames -> {
                                                val field = prop as Field<HasId<Comparable<Comparable<*>>>, IsRawString?>
                                                val path =
                                                    if (field.serializer.descriptor.isNullable) field.notNull
                                                    else field as Field<HasId<Comparable<Comparable<*>>>, IsRawString>
                                                path.raw.mapCondition(Condition.StringContains(searchText, true))
                                            }
                                            else -> null
                                        }
                                    }

                                    if (stringConditions.isNotEmpty()) {
                                        Condition.Or(stringConditions)
                                    } else {
                                        Condition.Always
                                    }
                                }
                                cache.query(Query(condition, listOf()), cache.defaultRefreshPolicy.poll(1.minutes))()
                            }

                            // Search input
                            fieldTheme.textInput {
                                hint = "Search..."
                                content bind textSearch
                            }

                            // Results list
                            expanding.recyclerView {
                                children(items, id = { it._id }) { itemReactive ->
                                    card.button {
                                        text {
                                            content = "..."
                                            reactiveSuspending {
                                                content = typeInfo.renderToString(itemReactive()._id)
                                            }
                                        }
                                        action = Action("Select", Icon.done) {
                                            value set itemReactive()._id
                                            closePopovers()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Link to open the referenced item
                padded.link {
                    icon(Icon.externalLink.copy(width = 1.rem, height = 1.rem), "Open")
                    ::to label@{
                        val id = value() as? Comparable<Comparable<*>> ?: return@label null
                        typeInfo.page(id)
                    }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override fun view(context: RenderContext<Any?>, value: Reactive<Any?>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit {
        val anno = context.getReferencesAnno()!!    // checked for in priority

        val typeName = anno.values["references"]!!
            .let { it as SerializableAnnotationValue.ClassValue }.fqn

        val typeInfo = module.typeInfo(typeName)!!
            as TypeInfo<HasId<Comparable<Comparable<*>>>, Comparable<Comparable<*>>>

        return {
            link {
                ::to label@{
                    val id = value() as? Comparable<Comparable<*>> ?: return@label null
                    typeInfo.page(id)
                }
                text {
                    reactiveSuspending {
                        content = (value() as? Comparable<Comparable<*>>)
                            ?.let { typeInfo.renderToString(it) }
                            ?: "None"
                    }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override fun cellView(context: RenderContext<Any?>, value: Reactive<Any?>, module: FormModule): ElementWriter.CanAddTheme.() -> Unit {
        val anno = context.getReferencesAnno()!!    // checked for in priority

        val typeName = anno.values["references"]!!
            .let { it as SerializableAnnotationValue.ClassValue }.fqn

        val typeInfo = module.typeInfo(typeName)!!
            as TypeInfo<HasId<Comparable<Comparable<*>>>, Comparable<Comparable<*>>>

        return {
            text {
                reactiveSuspending {
                    content = (value() as? Comparable<Comparable<*>>)
                        ?.let { typeInfo.renderToString(it) }
                        ?: "—"
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> {
        val typeName = referencedTypeName(context)!!
        val typeInfo = module.typeInfo(typeName)!! as TypeInfo<HasId<Comparable<Comparable<*>>>, Comparable<Comparable<*>>>
        val ids = values.filterNotNull().distinct() as List<Comparable<Comparable<*>>>
        val titles = try {
            // Not renderToString, which looks records up one at a time.  The uncached endpoint, because the cache's
            // query answers at once with only the rows it already holds.  Chunked so no request names too many IDs.
            ids.chunked(500).flatMap { chunk ->
                typeInfo.cache().uncached.query(
                    Query(Condition.OnField(typeInfo.serializer._id(), Condition.Inside(chunk.toSet())), limit = chunk.size)
                )
            }.associate { it._id to typeInfo.serializer.titleOf(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("WARN: Could not look up the titles of $typeName, so they export as IDs. $e")
            return values.map { it?.toString() ?: "" }
        }
        // "?" for a record that no longer exists or can't be read, as the admin's reference cell shows it.
        return values.map { if (it == null) "" else titles[it] ?: "?" }
    }

    override fun columnWidth(context: RenderContext<Any?>, module: FormModule): Double = 16.0
    override fun labeledForm(
        context: RenderContext<Any?>,
        value: MutableReactive<Any?>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldWithoutBorder(label, description, validate = value as? IssueTracking) { form(context, value, module)() }
    }

    override fun labeledView(
        context: RenderContext<Any?>,
        value: Reactive<Any?>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldWithoutBorder(label, description) { view(context, value, module)() }
    }
}

private const val REFERENCES_FQN = "com.lightningkite.services.data.References"
private const val MULTIPLE_REFERENCES_FQN = "com.lightningkite.services.data.MultipleReferences"

public fun FormModule.registerForeignKey() {
    register(Selector(annotation = REFERENCES_FQN), ForeignKeyRenderer)
    register(Selector(annotation = MULTIPLE_REFERENCES_FQN), ForeignKeyRenderer)
}
