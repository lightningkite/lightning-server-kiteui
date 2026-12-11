@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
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
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.data.serialNameFQN
import com.lightningkite.services.database.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.StructureKind
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes

/** Marks a record's own `_id`, which references the record itself rather than another one. */
internal const val IS_PRIMARY_KEY_FQN: String = "com.lightningkite.kiteui.forms.IsPrimaryKey"

private fun RenderContext<*>.referencesAnnotation(): SerializableAnnotation? =
    fieldAnnotations.find { it.fqn == Annotations.References || it.fqn == Annotations.MultipleReferences }
        // Only @References can be put on a type, such as a typed ID.
        ?: serializer.descriptor.annotations.asSequence().mapNotNull(SerializableAnnotation::parseOrNull).find { it.fqn == Annotations.References }

/** The serial name of the model this value references, by a field or typed-ID `@References`; null when none. */
internal fun referencedTypeName(context: RenderContext<*>): String? =
    (context.referencesAnnotation()?.values?.get("references") as? SerializableAnnotationValue.ClassValue)?.fqn

// A record's own key isn't a reference, and on a collection the reference describes each element.
private fun isReference(context: RenderContext<*>, module: FormModule): Boolean =
    referencedTypeName(context)?.let { module.typeInfo(it) } != null &&
        !context.hasAnnotation(IS_PRIMARY_KEY_FQN) &&
        context.serializer.descriptor.kind != StructureKind.LIST

@Suppress("UNCHECKED_CAST")
private fun referencedType(context: RenderContext<*>, module: FormModule) =
    module.typeInfo(referencedTypeName(context)!!)!! as TypeInfo<HasId<Comparable<Comparable<*>>>, Comparable<Comparable<*>>>

/** A reference as the referenced record's title. */
internal object ReferenceTitle : ViewRenderer<Any?> {
    override val id = RendererId("reference-title")
    override val name = "Title"
    override val intent = "Names the referenced record in a cell, without a link."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 16.rem
    // Above the id's own renderer (1, a Uuid's or a String's) and a record's title (0.6), where the module knows the type.
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float? = if (isReference(context, module)) 2f else null

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val typeInfo = referencedType(context, module)
        text {
            reactiveSuspending {
                @Suppress("UNCHECKED_CAST")
                content = typeInfo.renderToString(value() as Comparable<Comparable<*>>)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> {
        val typeInfo = referencedType(context, module)
        val ids = values.distinct() as List<Comparable<Comparable<*>>>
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
            println("WARN: Could not look up the titles of ${referencedTypeName(context)}, so they export as IDs. $e")
            return values.map { it.toString() }
        }
        // "?" for a record that no longer exists or can't be read, as the admin's reference cell shows it.
        return values.map { titles[it] ?: "?" }
    }
}

/** A reference as a link to the referenced record, and picked from a searchable menu of them. */
internal object Reference : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("reference")
    override val name = "Reference"
    override val intent = "Links to the referenced record, and picks one by searching."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 16.rem
    // Above the id's own renderer (1, a Uuid's or a String's) and a record's title (0.6), where the module knows the type.
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float? = if (isReference(context, module)) 2f else null

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val typeInfo = referencedType(context, module)
        link {
            @Suppress("UNCHECKED_CAST")
            ::to { typeInfo.page(value() as Comparable<Comparable<*>>) }
            text {
                reactiveSuspending {
                    @Suppress("UNCHECKED_CAST")
                    content = typeInfo.renderToString(value() as Comparable<Comparable<*>>)
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val typeInfo = referencedType(context, module)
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

                        fieldTheme.textInput {
                            hint = "Search..."
                            content bind textSearch
                        }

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

internal fun FormModule.registerForeignKey() {
    for (annotation in listOf(Annotations.References, Annotations.MultipleReferences)) {
        register(TypeMatch.annotated(annotation, TypeMatch.anything), Place.Line, ReferenceTitle)
        register(TypeMatch.annotated(annotation, TypeMatch.anything), Place.Block, Reference)
        register(TypeMatch.annotated(annotation, TypeMatch.anything), Reference)
    }
}
