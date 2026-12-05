@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.FileReference
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.SubtextSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.atTopEnd
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.l2.dialog
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.AppScope
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.asyncReactive
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.VirtualInstance
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.serializableAnnotations
import com.lightningkite.services.database.validation.AnnotationValidators
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule

/**
 * Central registry for type renderers.
 *
 * FormModule manages renderer registration and selection. Register renderers with
 * [register], then use [form], [view], [cellForm], [cellView] to render values.
 *
 * ## Selection Algorithm
 * 1. Filter renderers where [Selector.matches] returns true
 * 2. For each matching renderer, compute [Renderer.priority]
 * 3. Select the renderer with highest priority
 *
 * ## Usage
 * ```kotlin
 * val module = FormModule().apply {
 *     register(Selector(type = "kotlin.String"), StringRenderer)
 *     register(Selector(kind = SerialKind.ENUM), EnumRenderer)
 *     // ... more registrations
 * }
 *
 * // Render a form
 * viewWriter.apply(module.form(context, mutableValue))
 * ```
 *
 * by Claude
 */
public class FormModule {

    private val renderers = mutableListOf<Pair<Selector, Renderer<*>>>()

    // ===== External Service Configuration =====

    /**
     * File upload handler. Set this to enable file upload functionality.
     *
     * When set, ServerFileRenderer will show an upload button that calls this function.
     * The function should upload the file and return the resulting ServerFile.
     */
    public var fileUpload: (suspend (FileReference) -> ServerFile)? = null

    /**
     * Type info resolver for foreign keys. Set this to enable foreign key rendering.
     *
     * When set, ForeignKeyRenderer will use this to resolve @References annotations
     * and provide selection UI for related entities.
     *
     * @param typeName The fully qualified class name of the referenced type
     * @return TypeInfo for the type, or null if not available
     */
    public var typeInfo: (typeName: String) -> TypeInfo<*, *>? = { null }

    /** Every type [typeInfo] knows, for looking across them; see [reverseRelations]. */
    public var types: () -> Collection<TypeInfo<*, *>> = { emptyList() }

    /** Who is signed in, for "is me" filters; null when unknown. */
    public var signedIn: SignedIn? = null

    /**
     * Kotlinx serialization module for resolving contextual serializers.
     *
     * Used by renderers that need to resolve @Contextual types, such as SortPathRenderer.
     *
     * by Claude
     */
    public var serializersModule: SerializersModule = EmptySerializersModule()

    // ===== Field Visibility Control =====
    // by Claude - migrated from forms for admin panel support

    /**
     * Maps annotation FQNs to visibility overrides.
     *
     * Used to control how fields with certain annotations are rendered:
     * - HIDDEN: Field is not rendered at all
     * - READ: Field is rendered read-only (view mode even in forms)
     * - EDIT: Field is rendered normally (editable in forms)
     *
     * Default settings hide admin-only fields and make denormalized fields read-only.
     */
    public val visibilitySettings: MutableMap<String, FieldVisibility> = mutableMapOf(
        "com.lightningkite.services.data.AdminHidden" to FieldVisibility.HIDDEN,
        "com.lightningkite.services.data.Denormalized" to FieldVisibility.READ,
        "com.lightningkite.services.data.AdminViewOnly" to FieldVisibility.READ
    )

    // ===== Renderer Switching =====
    // by Claude

    /**
     * Enable renderer switching UI.
     *
     * When true, labeled forms/views show a small dropdown to switch between
     * compatible renderers. Useful for debugging or when multiple renderers
     * are valid for a type.
     */
    public var enableRendererSwitching: Boolean = false

    /**
     * Stores user-selected renderers, keyed by [selectionKey].
     * Only used when [enableRendererSwitching] is true.
     */
    internal val rendererSelections: MutableMap<String, Renderer<*>> = mutableMapOf()

    public var fieldOrder: FieldOrder = FieldOrder.Importance

    /** Checks @MaxLength, @MaxSize, @IntegerRange, @FloatRange, @ExpectedPattern. */
    public var validators: AnnotationValidators = AnnotationValidators()

    /**
     * Whether a saved record's `_id` can be edited.  Changing it makes a different record, so by default it is
     * read-only once saved; while creating, it is always editable.
     */
    public var savedIdsEditable: Boolean = false

    public fun copy(): FormModule = FormModule().also {
        it.renderers.addAll(renderers)
        it.fileUpload = fileUpload
        it.typeInfo = typeInfo
        it.types = types
        it.signedIn = signedIn
        it.serializersModule = serializersModule
        it.visibilitySettings.putAll(visibilitySettings)
        it.enableRendererSwitching = enableRendererSwitching
        it.rendererSelections.putAll(rendererSelections)
        it.fieldOrder = fieldOrder
        it.validators = validators
        it.savedIdsEditable = savedIdsEditable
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
     * other [record] is being created.  Fields are read-only while the permissions load, and a saved record's `_id`
     * is read-only unless [savedIdsEditable].
     */
    public fun <T> visibility(record: Reactive<T>, path: AnyOptic<T>): Reactive<FieldVisibility> {
        if (record !is Draft<*>) return Constant(annotationVisibility(path))
        @Suppress("UNCHECKED_CAST")
        return savedVisibility((record as Draft<T>).published, path)
    }

    /** [visibility] of [path] on a record that is saved as [saved]. */
    internal fun <T> savedVisibility(saved: Reactive<T>, path: AnyOptic<T>): Reactive<FieldVisibility> {
        val byRules = savedRulesVisibility(path)
        if (byRules == FieldVisibility.HIDDEN) return Constant(byRules)
        // Reads only the saved value, so typing into a draft doesn't recalculate; remember skips unchanged results.
        return remember {
            val saved = saved()
            val permissions = permissionsAt(saved, path) ?: return@remember byRules
            if (permissions.state { !it.ready }) return@remember minOf(byRules, FieldVisibility.READ)
            @Suppress("UNCHECKED_CAST")
            visibilityUnder(permissions() as ModelPermissions<T>?, byRules, saved, path)
        }
    }

    /** [savedVisibility] of [path] on [saved], once the type's permissions have loaded: for reading records outside a screen. */
    internal suspend fun <T> loadedVisibility(saved: T, path: AnyOptic<T>): FieldVisibility {
        val byRules = savedRulesVisibility(path)
        if (byRules == FieldVisibility.HIDDEN) return byRules
        @Suppress("UNCHECKED_CAST")
        return visibilityUnder(permissionsAt(saved, path)?.awaitOnce() as ModelPermissions<T>?, byRules, saved, path)
    }

    private fun savedRulesVisibility(path: AnyOptic<*>): FieldVisibility {
        val byAnnotation = annotationVisibility(path)
        val isOwnId = path.fields.singleOrNull()?.name == "_id"
        return if (isOwnId && !savedIdsEditable) minOf(byAnnotation, FieldVisibility.READ) else byAnnotation
    }

    private fun <T> visibilityUnder(permissions: ModelPermissions<T>?, byRules: FieldVisibility, saved: T, path: AnyOptic<T>): FieldVisibility {
        if (permissions == null) return byRules
        val byPermissions = try {
            permissions.fieldVisibility(saved, path)
        } catch (e: Exception) {
            println("WARN: Could not apply permissions to ${path.fields.joinToString(".") { it.name }}; it follows annotations only. $e")
            return byRules
        }
        return minOf(byRules, byPermissions)
    }

    /**
     * Why [record]'s value at [path] can't be saved by the type's update restrictions (see [limitedToIssue]), or null.
     * Only a saved record, a [Draft], has restrictions; nothing is reported while its permissions load.
     */
    internal fun <T> limitedToIssueAt(record: Reactive<T>, path: AnyOptic<T>): Reactive<String?> {
        if (record !is Draft<*>) return Constant(null)
        @Suppress("UNCHECKED_CAST")
        val published = (record as Draft<T>).published
        return remember {
            val saved = published()
            val permissions = permissionsAt(saved, path) ?: return@remember null
            if (permissions.state { !it.ready }) return@remember null
            @Suppress("UNCHECKED_CAST")
            val loaded = permissions() as ModelPermissions<T>? ?: return@remember null
            try {
                loaded.limitedToIssue(saved, record(), path)
            } catch (e: Exception) {
                println("WARN: Could not check the update restrictions on ${path.fields.joinToString(".") { it.name }}. $e")
                null
            }
        }
    }

    /** [validators]' issues with [value], keyed by dotted path; none, with a warning, when they can't be checked. */
    internal fun <T> annotationIssues(serializer: KSerializer<T>, value: T): Map<String, String> = try {
        validators.validateSkipSuspending(serializer, value)
    } catch (e: Exception) {
        println("WARN: Could not check the annotations of ${serializer.descriptor.serialName}. $e")
        emptyMap()
    }

    /** The permissions of the type that [path] starts at, which [saved] is; null when that type has none. */
    @OptIn(InternalSerializationApi::class)
    private fun permissionsAt(saved: Any?, path: AnyOptic<*>): Reactive<ModelPermissions<*>?>? {
        val typeName = (path.fields.firstOrNull() as? Field.Generated<*, *>)?.parent?.descriptor?.serialName
            ?: (saved as? VirtualInstance)?.type?.descriptor?.serialName
            ?: return null
        return permissionsOf(typeName)
    }

    // Per module, not copied by copy(): a copy may be given a different typeInfo.  A null value means none could be loaded.
    private val permissionsByType = HashMap<String, Reactive<ModelPermissions<*>?>>()

    private fun permissionsOf(typeName: String): Reactive<ModelPermissions<*>?>? =
        permissionsByType.getOrPut(typeName) {
            val info = typeInfo(typeName) ?: return null
            AppScope.asyncReactive {
                try {
                    info.permissions()
                } catch (e: Exception) {
                    println("WARN: Could not load the permissions of $typeName; its fields follow annotations only. $e")
                    null
                }
            }
        }

    /** The most restrictive of [visibilitySettings] over every field [path] passes through. */
    private fun annotationVisibility(path: AnyOptic<*>): FieldVisibility =
        path.fields
            .flatMap { it.serializableAnnotations + it.serializer.serializableAnnotations }
            .mapNotNull { visibilitySettings[it.fqn] }
            .minOrNull()
            ?: FieldVisibility.EDIT

    /**
     * Generate a unique key for storing renderer selection.
     * Based on serializer name and field annotations.
     */
    public fun <T> selectionKey(context: RenderContext<T>): String {
        val typeName = context.serializer.descriptor.serialName
        val annotations = context.fieldAnnotations.joinToString(",") { it.fqn }
        return if (annotations.isEmpty()) typeName else "$typeName|$annotations"
    }

    /**
     * Get all compatible renderers for a context, sorted by priority (highest first).
     *
     * Only includes renderers with priority >= 0.
     */
    @Suppress("UNCHECKED_CAST")
    public fun <T> selectAll(context: RenderContext<T>): List<Renderer<T>> {
        return renderers
            .filter { (selector, _) -> selector.matches(context) }
            .map { (_, renderer) -> renderer as Renderer<T> }
            .filter { it.priority(context, this) >= 0f }
            .sortedByDescending { it.priority(context, this) }
    }

    /**
     * Get the currently selected renderer for a context.
     *
     * If [enableRendererSwitching] is true and user has made a selection,
     * returns that selection. Otherwise returns the highest priority renderer.
     */
    @Suppress("UNCHECKED_CAST")
    public fun <T> selectWithOverride(context: RenderContext<T>): Renderer<T> {
        if (!enableRendererSwitching) return select(context)
        val key = selectionKey(context)
        return rendererSelections[key] as? Renderer<T> ?: select(context)
    }

    /**
     * Register a renderer with its matching selector.
     *
     * Renderers are evaluated in the order that produces highest priority for each context.
     * Multiple renderers can match; the one with highest [Renderer.priority] wins.
     */
    public fun <T> register(selector: Selector, renderer: Renderer<T>) {
        renderers.add(selector to renderer)
    }

    /**
     * Get all registered renderers with their selectors.
     *
     * Useful for debugging/testing to see what renderers are available.
     * by Claude
     */
    public val allRenderers: List<Pair<Selector, Renderer<*>>>
        get() = renderers.toList()

    /**
     * Select the best renderer for the given context.
     *
     * Filters by [Selector.matches], then picks the highest [Renderer.priority].
     *
     * @throws IllegalStateException if no renderer matches
     */
    @Suppress("UNCHECKED_CAST")
    public fun <T> select(context: RenderContext<T>): Renderer<T> {
        return renderers
            .filter { (selector, _) -> selector.matches(context) }
            .maxByOrNull { (_, renderer) ->
                (renderer as Renderer<T>).priority(context, this)
            }
            ?.second as? Renderer<T>
            ?: error("No renderer for ${context.serializer.descriptor.serialName}")
    }

    // ===== Convenience Methods =====

    /**
     * Create a [RenderContext] for a top-level value (no field annotations).
     */
    public fun <T> context(serializer: KSerializer<T>): RenderContext<T> =
        RenderContext(serializer)

    /**
     * Create a [RenderContext] for a field with its annotations.
     */
    public fun <T> context(
        serializer: KSerializer<T>,
        fieldAnnotations: List<SerializableAnnotation>
    ): RenderContext<T> = RenderContext(serializer, fieldAnnotations)

    // ===== Rendering Entry Points =====

    /**
     * Render an editable form for the value.
     */
    public fun <T> form(context: RenderContext<T>, value: MutableReactive<T>): ElementWriter.CanAddTheme.() -> Unit =
        select(context).form(context, value, this)

    /**
     * Render a read-only view of the value.
     */
    public fun <T> view(context: RenderContext<T>, value: Reactive<T>): ElementWriter.CanAddTheme.() -> Unit =
        select(context).view(context, value, this)

    /**
     * Render a compact editable cell.
     */
    public fun <T> cellForm(context: RenderContext<T>, value: MutableReactive<T>): ElementWriter.CanAddTheme.() -> Unit =
        select(context).cellForm(context, value, this)

    /**
     * Render a compact read-only cell.
     */
    public fun <T> cellView(context: RenderContext<T>, value: Reactive<T>): ElementWriter.CanAddTheme.() -> Unit =
        select(context).cellView(context, value, this)

    /**
     * Get the suggested column width for a type.
     */
    public fun <T> columnWidth(context: RenderContext<T>): Double? =
        select(context).columnWidth(context, this)

    // ===== Default Cell Form Implementation =====

    /**
     * Default cellForm implementation: shows cellView with edit button that opens dialog.
     *
     * This is used by [Renderer.cellForm] default implementation. Renderers for primitive
     * types should override cellForm to provide inline editing instead.
     */
    public fun <T> defaultCellForm(
        context: RenderContext<T>,
        value: MutableReactive<T>,
        renderer: Renderer<T>
    ): ElementWriter.CanAddTheme.() -> Unit = {
        row {
            expanding.frame { renderer.cellView(context, value, this@FormModule)() }
            unpadded.button {
                icon(editIcon, "Edit")
                onClick {
                    this.context.dialog { _ ->
                        renderer.form(context, value, this@FormModule)()
                    }
                }
            }
        }
    }

    // ===== Default Labeled Implementations =====
    // by Claude

    // ===== Labeled Form/View with Switcher =====
    // by Claude

    /**
     * Render a labeled form, optionally with renderer switcher.
     *
     * When [enableRendererSwitching] is true and multiple renderers match,
     * shows a small dropdown to switch between them.
     */
    public fun <T> labeledFormWithSwitcher(
        context: RenderContext<T>,
        value: MutableReactive<T>,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit {
        val renderers = selectAll(context)
        val selectedRenderer = selectWithOverride(context)

        // No switching if disabled or only one renderer
        if (!enableRendererSwitching) {
            return selectedRenderer.labeledForm(context, value, this, label, description)
        }

        // With switcher
        val key = selectionKey(context)
        return {
            val selected = Signal(selectedRenderer)
            frame {
                frame {
                    reactive {
                        clearChildren()
                        selected().labeledForm(context, value, this@FormModule, label, description)()
                    }
                }
                atTopEnd.sizeConstraints(width = 0.75.rem).themed(SubtextSemantic).select {
                    bind(selected, Constant(renderers)) { it.name }
                    selected.addListener {
                        rendererSelections[key] = selected.value
                    }
                }
            }
        }
    }

    /**
     * Render a labeled view, optionally with renderer switcher.
     *
     * When [enableRendererSwitching] is true and multiple renderers match,
     * shows a small dropdown to switch between them.
     */
    public fun <T> labeledViewWithSwitcher(
        context: RenderContext<T>,
        value: Reactive<T>,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit {
        val labeled = labeledViewOf(context, value, label, description)
        // Here rather than in each renderer, so every labeled value that is absent or empty reads alike.
        return {
            swapView {
                swapping(current = { value().isNotSet() }) { absent ->
                    if (absent) fieldWithoutBorder(label, description) { notSet() } else labeled()
                }
            }
        }
    }

    private fun Any?.isNotSet(): Boolean = when (this) {
        null -> true
        is String -> isBlank()
        is Collection<*> -> isEmpty()
        is Map<*, *> -> isEmpty()
        else -> false
    }

    private fun <T> labeledViewOf(
        context: RenderContext<T>,
        value: Reactive<T>,
        label: String,
        description: String?
    ): ElementWriter.CanAddTheme.() -> Unit {
        val renderers = selectAll(context)
        val selectedRenderer = selectWithOverride(context)

        // No switching if disabled or only one renderer
        if (!enableRendererSwitching || renderers.size <= 1) {
            return selectedRenderer.labeledView(context, value, this, label, description)
        }

        // With switcher
        val key = selectionKey(context)
        return {
            val selected = Signal(selectedRenderer)
            frame {
                frame {
                    reactive {
                        clearChildren()
                        selected().labeledView(context, value, this@FormModule, label, description)()
                    }
                }
                atTopEnd.sizeConstraints(width = 8.rem).themed(SubtextSemantic).select {
                    bind(selected, Constant(renderers)) { it.name }
                    selected.addListener {
                        rendererSelections[key] = selected.value
                    }
                }
            }
        }
    }

}

public enum class FieldOrder { Importance, Declared }
