@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.SerializableAnnotationValue
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.data.titleCase
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.StructureKind

/** Renders a data class as [FormModule.defaultFields], laid out as [fields] does. */
public object DataClassRenderer : Renderer<Any> {
    override val name: String = "Fields"

    override fun priority(context: RenderContext<Any>, module: FormModule): Float {
        val descriptor = context.serializer.descriptor
        if (descriptor.kind != StructureKind.CLASS) return -1f
        if (context.serializer.fields.isNullOrEmpty()) return -1f
        // Lower priority to let more specific renderers win
        return 0.6f
    }

    override fun form(
        context: RenderContext<Any>,
        value: MutableReactive<Any>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit {
        val fields = childFields(context, value, module)
        val editable = value.validated()
        return { fieldRows(module, fields) { editableField(module, editable, it) } }
    }

    override fun view(
        context: RenderContext<Any>,
        value: Reactive<Any>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit {
        val fields = childFields(context, value, module)
        return { fieldRows(module, fields) { readOnlyField(module, value, it) } }
    }

    /**
     * The fields to show of [value], each located in the record being edited: the record that holds [value] when the
     * context says where it sits, otherwise [value] itself, which stays the caller's reactive (a `Draft`, say) rather
     * than a wrapper of it.
     */
    private fun childFields(context: RenderContext<Any>, value: Reactive<Any>, module: FormModule): List<FormField<Any>> {
        val ownerSerialName = context.serializer.descriptor.serialName
        return module.defaultFields(context.serializer).map { field ->
            val location = context.location?.child(field) ?: FieldLocation(value, field)
            FormField(field, field.displayName, location, ownerSerialName)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <R> FieldLocation<R>.child(field: Field<*, *>): FieldLocation<R> =
        FieldLocation(record, (path as Optic<R, Any?>) + (field as Field<Any?, Any?>))

    override fun cellView(
        context: RenderContext<Any>,
        value: Reactive<Any>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit {
        val title = titleField(context) ?: return { text { ::content { value().toString() } } }
        val titleContext = RenderContext(title.serializer, title.serializableAnnotationsWithPkAnnotationIfId(context.serializer.descriptor.serialName))
        return {
            module.cellView(titleContext, value.lens { title.get(it) })()
        }
    }

    override suspend fun exportText(context: RenderContext<Any>, value: Any, module: FormModule): String {
        val title = titleField(context) ?: return value.toString()
        val titleContext = RenderContext(title.serializer, title.serializableAnnotationsWithPkAnnotationIfId(context.serializer.descriptor.serialName))
        return module.select(titleContext).exportText(titleContext, title.get(value), module)
    }

    /** The field a cell or an export shows for the whole record: its name, title, subject or label, else its first. */
    @Suppress("UNCHECKED_CAST")
    private fun titleField(context: RenderContext<Any>): Field<Any, Any?>? = context.serializer.fields?.let {
        it.find { it.name == "name" }
            ?: it.find { it.name == "title" }
            ?: it.find { it.name == "subject" }
            ?: it.find { it.name == "label" }
            ?: it.firstOrNull()
    } as Field<Any, Any?>?

    // cellForm uses default dialog behavior

    override fun columnWidth(context: RenderContext<Any>, module: FormModule): Double = 30.0

    // Data classes use a section header instead of the field() wrapper to avoid nesting labels
    override fun labeledForm(
        context: RenderContext<Any>,
        value: MutableReactive<Any>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        col {
            sectionHeader(label, description)
            form(context, value, module)()
        }
    }

    override fun labeledView(
        context: RenderContext<Any>,
        value: Reactive<Any>,
        module: FormModule,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit = {
        col {
            sectionHeader(label, description)
            view(context, value, module)()
        }
    }
}

private fun ViewWriter.sectionHeader(label: String, description: String?) {
    row {
        h4(label)
        description?.let { centered.textPopover(it).icon(Icon.info.copy(width = 1.rem, height = 1.rem), "Info") }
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

public fun FormModule.registerObject() {
    register(Selector(kind = StructureKind.CLASS), DataClassRenderer)
}

internal fun Field<*, *>.serializableAnnotationsWithPkAnnotationIfId(fqn: String) = if(this.name == "_id" && this.serializableAnnotations.any {
    it.fqn == "com.lightningkite.services.data.References" && (it.values["references"] as? SerializableAnnotationValue.ClassValue)?.fqn == fqn
}) serializableAnnotations + SerializableAnnotation(ForeignKeyRenderer.IS_PRIMARY_KEY_FQN, mapOf()) else serializableAnnotations
