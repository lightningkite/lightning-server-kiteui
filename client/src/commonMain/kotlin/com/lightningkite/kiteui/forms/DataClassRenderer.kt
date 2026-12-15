@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.H4Semantic
import com.lightningkite.kiteui.models.HeaderSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.SerializableAnnotationValue
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.data.titleCase
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.StructureKind

/** A record as its title fields in a row: in a cell, on a card, as a heading. */
internal object RecordTitleViewRenderer : ViewRenderer<Any?> {
    override val id = RendererId("title")
    override val name = "Title"
    override val intent = "Names the record by its title fields."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 30.rem

    // At the record's own place, so an override of a title field at Title changes the heading and not a cell.
    private fun titleContext(context: RenderContext<Any?>, path: Optic<Any?, *>, location: FieldLocation<*>?): RenderContext<Any?> =
        context.child(
            path.readSerializer,
            context.place,
            location,
            path.fields.last().serializableAnnotationsWithPkAnnotationIfId(context.serializer.descriptor.serialName),
        )

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        row {
            for (path in module.describe(context.serializer).title) {
                val location = context.location?.child(path) ?: FieldLocation(value, path)
                module.view(titleContext(context, path, location), value.lens { path.get(it) })()
            }
        }
    }

    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> {
        val textsByTitle = module.describe(context.serializer).title.map { path ->
            module.exportTexts(titleContext(context, path, context.location?.child(path)), values.map { path.get(it) })
        }
        return values.indices.map { row -> textsByTitle.joinToString(" ") { it[row] } }
    }
}

/**
 * A stored record (one of [FormModule.types]) boxed in a list: its title with its status chips at the line's end, then
 * the other fields its table shows by default across the card, a small label over each value.  The whole card links to the record's page when it has one.
 */
internal object RecordCardViewRenderer : ViewRenderer<Any?> {
    override val id = RendererId("record-card")
    override val name = "Card"
    override val intent = "Shows the record's title, status and main fields, and opens it."

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val serializer = context.serializer
        val page = module.typeInfo(serializer.descriptor.serialName)!!.page as (Any?) -> (() -> Page)?
        val description = module.describe(serializer)
        val lines = serializer.defaultColumns().filter { it !in description.title && it !in description.statuses }
        link {
            ::to { page((value() as HasId<*>)._id) }
            col {
                gap = 0.5.rem
                row {
                    expanding.themed(HeaderSemantic + H4Semantic).frame {
                        module.view(context.child(serializer, Place.Title, context.location), value)()
                    }
                    statusChips(value, serializer)
                }
                rowWrapping {
                    gap = 1.5.rem
                    for (path in lines) {
                        val location = context.location?.child(path) ?: FieldLocation(value, path)
                        val visibility = module.savedVisibility(value, path)
                        shownWhen { visibility() != FieldVisibility.HIDDEN }.sizeConstraints(minWidth = 8.rem).col {
                            gap = 0.rem
                            subtext(path.fields.joinToString(" ") { it.displayName })
                            module.view(
                                context.child(path.readSerializer, Place.Line, location, path.fields.last().serializableAnnotationsWithPkAnnotationIfId(serializer.descriptor.serialName)),
                                value.lens { path.get(it) },
                            )()
                        }
                    }
                }
            }
        }
    }
}

/**
 * A record as [FormModule.defaultFields] under its label: laid out as [fields] does, but inside another record (the
 * context has a location) its fields flow along lines, as they belong together.  On a type with an editor of its own,
 * such as a coordinate or a date range, it is only for developers.
 */
internal class FieldsRenderer(override val developer: Boolean) : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("fields")
    override val name = "Fields"
    override val intent = "Shows and edits each field, in rows."
    override val drawsLabel = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 30.rem

    /**
     * The fields to show of [value], each located in the record being edited: the record that holds [value] when the
     * context says where it sits, otherwise [value] itself, which stays the caller's reactive (a `Draft`, say) rather
     * than a wrapper of it.
     */
    private fun childFields(context: RenderContext<Any?>, value: Reactive<Any?>, module: FormModule): List<FormField<Any?>> {
        val ownerSerialName = context.serializer.descriptor.serialName
        return module.defaultFields(context.serializer).map { field ->
            val location = context.location?.child(field) ?: FieldLocation(value, field)
            FormField(field, field.displayName, location, ownerSerialName, context.enclosing)
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val fields = childFields(context, value, module)
        col {
            sectionHeading(context)
            if (context.location == null) fieldRows(module, fields, sizeToContent = false) { readOnlyField(module, value, it) }
            else fieldFlow(module, fields) { readOnlyField(module, value, it) }
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val fields = module.markingRequired(childFields(context, value, module))
        col {
            sectionHeading(context)
            if (context.location == null) fieldRows(module, fields, sizeToContent = true) { editableField(module, value, it) }
            else fieldFlow(module, fields) { editableField(module, value, it) }
        }
    }
}

public val Field<*, *>.displayName: String
    get() = serializableAnnotations.find { it.fqn == Annotations.DisplayName }
        ?.values?.get("text")
        ?.let { it as? SerializableAnnotationValue.StringValue }?.value
        ?: if (name == "_id") "ID" else name.titleCase()

public val Field<*, *>.doesNotNeedLabel: Boolean
    get() = serializableAnnotations.any { it.fqn == Annotations.DoesNotNeedLabel }

public val Field<*, *>.sentence: String?
    get() = serializableAnnotations.find { it.fqn == Annotations.Sentence }
        ?.values?.values?.firstOrNull()
        ?.let { it as? SerializableAnnotationValue.StringValue }?.value

public val Field<*, *>.importance: Int
    get() = serializableAnnotations.find { it.fqn == Annotations.Importance }
        ?.values?.values?.firstOrNull()
        ?.let { it as? SerializableAnnotationValue.ByteValue }?.value?.toInt()
        ?: when (name) {
            "_id" -> if (serializer.descriptor.serialName.contains("Uuid")) 8 else 1
            "title", "subject" -> 1
            "name", "email", "phone" -> 2
            else -> 7
        }

/** Get the `@Group` annotation value, if present. */
public val Field<*, *>.group: String?
    get() = serializableAnnotations.find { it.fqn == Annotations.Group }
        ?.values?.values?.firstOrNull()
        ?.let { it as? SerializableAnnotationValue.StringValue }?.value

internal fun FormModule.registerRecords() {
    // A type with an editor of its own, like a coordinate, is drawn by that renderer in a line too, and its fields are
    // only for developers; the module knows which types have one.
    val plainRecord = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.CLASS),
        requireNullable = false,
        requireOther = { context, module -> !context.serializer.fields.isNullOrEmpty() && !module.hasOwnEditor(context) },
        priority = 0.6,
    )
    register(plainRecord, Place.Line, RecordTitleViewRenderer)
    val fields = FieldsRenderer(developer = false)
    register(plainRecord, Place.Block, fields)
    register(plainRecord, fields)
    val recordWithOwnEditor = plainRecord.copy(
        requireOther = { context, module -> !context.serializer.fields.isNullOrEmpty() && module.hasOwnEditor(context) },
    )
    val developerFields = FieldsRenderer(developer = true)
    register(recordWithOwnEditor, Place.Block, developerFields)
    register(recordWithOwnEditor, developerFields)
    // Only a stored record has a page to open; the module knows which are.
    register(
        RendererMatch(
            requireKinds = setOf(StructureKind.CLASS),
            requireOther = { context, module -> module.typeInfo(context.serializer.descriptor.serialName) != null },
            priority = 0.6,
        ),
        Place.Card,
        RecordCardViewRenderer,
    )
}

internal fun Field<*, *>.serializableAnnotationsWithPkAnnotationIfId(fqn: String) = if(this.name == "_id" && this.serializableAnnotations.any {
    it.fqn == "com.lightningkite.services.data.References" && (it.values["references"] as? SerializableAnnotationValue.ClassValue)?.fqn == fqn
}) serializableAnnotations + SerializableAnnotation(IS_PRIMARY_KEY_FQN, mapOf()) else serializableAnnotations
