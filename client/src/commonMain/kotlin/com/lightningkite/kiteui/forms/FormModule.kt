@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.FileReference
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.validation.AnnotationValidators
import com.lightningkite.services.data.FloatRange
import com.lightningkite.services.data.IntegerRange
import com.lightningkite.services.data.MaxLength
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule

/**
 * Where renderers are registered by [Place] and chosen for a [RenderContext], with what the forms need to know about
 * the app: its model [types], file uploads, field visibility.
 *
 * ```kotlin
 * val module = FormModule().apply {
 *     defaults()
 *     register(RendererMatch.type(Rating.serializer(), priority = 3.0), Place.Line, Stars)
 * }
 * with(module) { fieldForm(task, Task.summary) }
 * ```
 *
 * How a renderer is chosen is in `FormModule.selection.kt`; field visibility, permissions and validation are in
 * `permissions.kt`.
 */
public class FormModule {

    /** Uploads a chosen file and returns it as a [ServerFile]; without it, a file can't be uploaded. */
    public var fileUpload: (suspend (FileReference) -> ServerFile)? = null

    /**
     * The model types the forms know: a `@References` field to one of them renders as a foreign key (see [typeInfo]),
     * its permissions lock fields, and [reverseRelations] looks across them.
     */
    public var types: List<TypeInfo<*, *>> = emptyList()
        set(value) {
            field = value
            typesBySerialName = value.associateBy { it.serializer.descriptor.serialName }
            permissionsByType = HashMap()
        }
    private var typesBySerialName: Map<String, TypeInfo<*, *>> = emptyMap()

    /** The entry of [types] whose serial name is [typeName], or null. */
    public fun typeInfo(typeName: String): TypeInfo<*, *>? = typesBySerialName[typeName]

    // Each type's TypeInfo.permissions, loaded once and shared with copy()s until one is given its own types.
    internal var permissionsByType = HashMap<String, Reactive<Result<ModelPermissions<*>>>>()

    /** Who is signed in, for "is me" filters: null until known, and when it can't be. */
    public var signedIn: Reactive<SignedIn?> = Constant(null)

    /** Resolves `@Contextual` types, for renderers that need them, such as the sort picker. */
    public var serializersModule: SerializersModule = EmptySerializersModule()

    /**
     * Annotation FQNs to how a field carrying one is drawn: HIDDEN not at all, READ read-only even in a form, EDIT
     * normally.  By default admin-only fields are hidden and denormalized fields read-only.
     */
    public val visibilitySettings: MutableMap<String, FieldVisibility> = mutableMapOf(
        "com.lightningkite.services.data.AdminHidden" to FieldVisibility.HIDDEN,
        "com.lightningkite.services.data.Denormalized" to FieldVisibility.READ,
        "com.lightningkite.services.data.AdminViewOnly" to FieldVisibility.READ
    )

    public var fieldOrder: FieldOrder = FieldOrder.Importance

    /**
     * Checks @MaxLength, @MaxSize, @IntegerRange, @FloatRange, @ExpectedPattern; text over its limit and numbers out of
     * range say by how much and what is allowed, as a person reads it under the field.
     */
    public var validators: AnnotationValidators = AnnotationValidators() overwriteWith AnnotationValidators {
        validate<MaxLength, String> {
            if (it.length > size) "${it.length} of $size characters: ${it.length - size} too many" else null
        }
        validate<IntegerRange, Int> { if (it !in min..max) "Must be from $min to $max" else null }
        validate<IntegerRange, Long> { if (it !in min..max) "Must be from $min to $max" else null }
        validate<FloatRange, Double> {
            if (it !in min..max) "Must be from ${min.toString().removeSuffix(".0")} to ${max.toString().removeSuffix(".0")}" else null
        }
    }

    /**
     * Whether a saved record's `_id` can be edited.  Changing it makes a different record, so by default it is
     * read-only once saved; while creating, it is always editable.
     */
    public var savedIdsEditable: Boolean = false

    /** The renderer chosen for each [ChoiceKey]; the app persists it. A choice no longer offered is ignored. */
    public var remembered: MutableReactive<Map<ChoiceKey, RendererId>> = Signal(emptyMap())

    /** Whether developer renderers (JSON, hex) are offered, and a single value's renderer may be chosen (see [rendererMenu]). */
    public var offerDeveloperRenderers: Boolean = false

    internal class Registration(
        val match: RendererMatch<*>,
        val renderer: Renderer<*>,
        val within: Enclosure?,
    )

    internal val viewRegistrations = mutableMapOf<Place, MutableList<Registration>>()
    internal val editRegistrations = mutableListOf<Registration>()

    internal val warned: MutableSet<String> = mutableSetOf()
    internal val warnedUnknownOwners: MutableSet<String> = mutableSetOf()

    // Worked out once per type: a table asks for its title on every row.
    private val descriptions = HashMap<KSerializer<*>, RecordDescription<*>>()

    // Every field of a record asks about the same value after each change, so the last answer is kept: one validation
    // per change rather than one per field.
    internal var lastValidated: Triple<KSerializer<*>, Any?, Map<String, String>>? = null

    public fun copy(): FormModule = FormModule().also {
        it.fileUpload = fileUpload
        it.types = types
        it.permissionsByType = permissionsByType
        it.signedIn = signedIn
        it.serializersModule = serializersModule
        it.visibilitySettings.putAll(visibilitySettings)
        it.fieldOrder = fieldOrder
        it.validators = validators
        it.savedIdsEditable = savedIdsEditable
        viewRegistrations.forEach { (place, registrations) -> it.viewRegistrations[place] = registrations.toMutableList() }
        it.editRegistrations.addAll(editRegistrations)
        it.remembered = remembered
        it.offerDeveloperRenderers = offerDeveloperRenderers
    }

    /** Draws values that [match] accepts at [place] with [renderer], at its priority; with [within], only inside that enclosure. */
    public fun <T> register(match: RendererMatch<T>, place: Place, renderer: ViewRenderer<T>, within: Enclosure? = null) {
        viewRegistrations.getOrPut(place) { mutableListOf() }.add(Registration(match, renderer, within))
    }

    /** Edits values that [match] accepts with [renderer], at its priority; with [within], only inside that enclosure. */
    public fun <T> register(match: RendererMatch<T>, renderer: EditRenderer<T>, within: Enclosure? = null) {
        editRegistrations.add(Registration(match, renderer, within))
    }

    /** The default first, then the others that apply by descending priority, then developer ones if allowed. */
    @Suppress("UNCHECKED_CAST")
    public fun <T> options(context: RenderContext<T>): List<ViewRenderer<T>> =
        offered(viewCandidates(context).candidates) as List<ViewRenderer<T>>

    /** The default first, then the others that apply by descending priority, then developer ones if allowed. */
    @Suppress("UNCHECKED_CAST")
    public fun <T> editOptions(context: RenderContext<T>): List<EditRenderer<T>> =
        offered(editCandidates(context)) as List<EditRenderer<T>>

    /** The renderer [view] draws [context] with, changing when [rendererMenu] chooses another. */
    public fun <T> chosen(context: RenderContext<T>): Reactive<ViewRenderer<T>> = remember {
        remembered()
        @Suppress("UNCHECKED_CAST")
        viewRenderer(context.notNull()) as ViewRenderer<T>
    }

    /** The renderer [form] edits [context] with, changing when [rendererMenu] chooses another. */
    public fun <T> chosenEditor(context: RenderContext<T>): Reactive<EditRenderer<T>> = remember {
        remembered()
        editRenderer(context)
    }

    /** The fields of a type that annotations don't hide, in [fieldOrder]. */
    public fun <T> defaultFields(serializer: KSerializer<T>): List<Field<T, *>> {
        val shown = (serializer.fields ?: error("${serializer.descriptor.serialName} has no fields"))
            .filter { annotationVisibility(it) != FieldVisibility.HIDDEN }
        return when (fieldOrder) {
            FieldOrder.Importance -> shown.sortedBy { it.importance }
            FieldOrder.Declared -> shown
        }
    }

    /**
     * Whether [path] of [record] is hidden, read-only or editable: the more restrictive of the annotation rules and the
     * type's [TypeInfo.permissions].  Permissions apply to a saved record, which is a [Draft]'s published value; any
     * other [record] is being created.  Fields are read-only while the permissions load and when they can't be loaded
     * (see [fields]), and a saved record's `_id` is read-only unless [savedIdsEditable].
     */
    public fun <T> visibility(record: Reactive<T>, path: AnyOptic<T>): Reactive<FieldVisibility> {
        if (record !is Draft<*>) return Constant(annotationVisibility(path))
        @Suppress("UNCHECKED_CAST")
        return savedVisibility((record as Draft<T>).published, path)
    }

    /** An editable form for the value. */
    public fun <T> form(context: RenderContext<T>, value: MutableValidated<T>): ElementWriter.CanAddTheme.() -> Unit {
        val editor = editRenderer(context)
        val inside = context.copy(enclosing = context.enclosing + Enclosure(context.place, editor.id))
        return {
            val writer = this
            with(this@FormModule) { with(editor) { writer.edit(inside, value) } }
        }
    }

    /**
     * A read-only view of the value, by the renderer for the value that isn't null; an absent value (see [isAbsent])
     * reads as that renderer's [ViewRenderer.empty], or else as a dash in a line and "Not set" anywhere else.
     */
    public fun <T> view(context: RenderContext<T>, value: Reactive<T>): ElementWriter.CanAddTheme.() -> Unit {
        val shown = context.notNull()
        val candidates = viewCandidates(shown)
        return view(context, value, viewRenderer(shown, candidates), candidates.place)
    }

    /** [view] by [viewer], a renderer offered for the not-null [context] at [drawnAt], such as a table column's choice. */
    internal fun <T> view(context: RenderContext<T>, value: Reactive<T>, viewer: ViewRenderer<Any?>, drawnAt: Place): ElementWriter.CanAddTheme.() -> Unit {
        val shown = context.notNull()
        val inside = shown.copy(enclosing = shown.enclosing + Enclosure(drawnAt, viewer.id))
        val draw: ElementWriter.CanAddTheme.(Reactive<Any?>) -> Unit = { present ->
            val writer = this
            with(this@FormModule) { with(viewer) { writer.view(inside, present) } }
        }
        if (!context.serializer.descriptor.isNullable && shown.serializer.descriptor.kind != PrimitiveKind.STRING) return { draw(value) }
        return {
            swapView {
                swapping(current = { isAbsent(value()) }) { absent ->
                    if (absent) subtext(viewer.absentText(shown))
                    else {
                        // The view may read a null once more before the swap replaces it.
                        var last: Any? = null
                        draw(value.lens { (it ?: last).also { last = it } })
                    }
                }
            }
        }
    }

    /** One spreadsheet cell per value, as [context]'s renderer at [Place.Line] writes it; a null is an empty cell. */
    public suspend fun <T> exportTexts(context: RenderContext<T>, values: List<T>): List<String> {
        val line = context.notNull().copy(place = Place.Line)
        return exportTexts(context, values, viewRenderer(line))
    }

    /** [exportTexts] by [viewer], a renderer offered at [Place.Line] for the not-null [context]. */
    internal suspend fun <T> exportTexts(context: RenderContext<T>, values: List<T>, viewer: ViewRenderer<Any?>): List<String> {
        val line = context.notNull().copy(place = Place.Line)
        val inside = line.copy(enclosing = line.enclosing + Enclosure(Place.Line, viewer.id))
        val texts = viewer.exportTexts(inside, values.filterNotNull(), this).iterator()
        return values.map { if (it == null) "" else texts.next() }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun <T> describe(serializer: KSerializer<T>): RecordDescription<T> =
        descriptions.getOrPut(serializer) { describeSchema(serializer) } as RecordDescription<T>
}

public enum class FieldOrder { Importance, Declared }

/**
 * Whether a value reads as absent: nothing, or text with nothing in it.  An empty collection isn't absent: it is drawn,
 * and says it is empty.
 */
internal fun isAbsent(value: Any?): Boolean = value == null || (value is String && value.isBlank())

/** What an absent value reads as: the renderer's own word, or else a dash in a line and "Not set" anywhere else. */
internal fun <T> ViewRenderer<T>.absentText(context: RenderContext<T>): String =
    empty(context) ?: if (context.place == Place.Line) "—" else "Not set"
