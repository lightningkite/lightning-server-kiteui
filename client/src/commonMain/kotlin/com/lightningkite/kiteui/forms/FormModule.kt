@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.FileReference
import com.lightningkite.kiteui.models.Dimension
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
import com.lightningkite.reactive.context.ReactiveContext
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
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.lensing.validation.validated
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Central registry for type renderers.
 *
 * FormModule manages renderer registration and selection. Register renderers with
 * [register], then use [form], [view], [cellForm], [cellView] to render values.
 *
 * ## Selection Algorithm
 * 1. Filter renderers where [Selector.matches] returns true
 * 2. For each matching renderer, compute [LegacyRenderer.priority]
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
 */
public class FormModule {

    private val renderers = mutableListOf<Pair<Selector, LegacyRenderer<*>>>()

    // ===== External Service Configuration =====

    /**
     * File upload handler. Set this to enable file upload functionality.
     *
     * When set, ServerFileRenderer will show an upload button that calls this function.
     * The function should upload the file and return the resulting ServerFile.
     */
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
    private var permissionsByType = HashMap<String, Reactive<Result<ModelPermissions<*>>>>()

    /** Who is signed in, for "is me" filters: null until known, and when it can't be. */
    public var signedIn: Reactive<SignedIn?> = Constant(null)

    /**
     * Kotlinx serialization module for resolving contextual serializers.
     *
     * Used by renderers that need to resolve @Contextual types, such as the sort picker.
     */
    public var serializersModule: SerializersModule = EmptySerializersModule()

    // ===== Field Visibility Control =====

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
    internal val rendererSelections: MutableMap<String, LegacyRenderer<*>> = mutableMapOf()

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
        it.types = types
        it.permissionsByType = permissionsByType
        it.signedIn = signedIn
        it.serializersModule = serializersModule
        it.visibilitySettings.putAll(visibilitySettings)
        it.enableRendererSwitching = enableRendererSwitching
        it.rendererSelections.putAll(rendererSelections)
        it.fieldOrder = fieldOrder
        it.validators = validators
        it.savedIdsEditable = savedIdsEditable
        viewRegistrations.forEach { (place, registrations) -> it.viewRegistrations[place] = registrations.toMutableList() }
        it.editRegistrations.addAll(editRegistrations)
        it.remembered = remembered
        it.offerDeveloperRenderers = offerDeveloperRenderers
    }

    // ===== Renderer places =====

    internal class Registration(
        val match: TypeMatch<*>,
        val renderer: Renderer<*>,
        val within: Enclosure?,
        val library: Boolean,
    ) {
        val plain: Boolean get() = !renderer.alternative && !renderer.developer
    }

    private val viewRegistrations = mutableMapOf<Place, MutableList<Registration>>()
    private val editRegistrations = mutableListOf<Registration>()

    /** True while [defaults] registers the library's renderers. */
    internal var registeringLibrary: Boolean = false

    /** Each type and field that nothing but `anything` matched, so each is warned about once. */
    internal val warnedUnmatched: MutableSet<String> = mutableSetOf()

    /** Each place and field whose declaring model wasn't known when keying a choice, so each is warned about once. */
    internal val warnedUnknownOwners: MutableSet<String> = mutableSetOf()

    /** Draws values that [match] accepts at [place] with [renderer]; with [within], only inside that enclosure. */
    public fun <T> register(match: TypeMatch<T>, place: Place, renderer: ViewRenderer<T>, within: Enclosure? = null) {
        viewRegistrations.getOrPut(place) { mutableListOf() }.add(Registration(match, renderer, within, registeringLibrary))
    }

    /** Edits values that [match] accepts with [renderer]; with [within], only inside that enclosure. */
    public fun <T> register(match: TypeMatch<T>, renderer: EditRenderer<T>, within: Enclosure? = null) {
        editRegistrations.add(Registration(match, renderer, within, registeringLibrary))
    }

    /** The default first, then alternatives, then developer ones if allowed. */
    @Suppress("UNCHECKED_CAST")
    public fun <T> options(context: RenderContext<T>): List<ViewRenderer<T>> =
        offered(viewCandidates(context)) as List<ViewRenderer<T>>

    /** The default first, then alternatives, then developer ones if allowed. */
    @Suppress("UNCHECKED_CAST")
    public fun <T> editOptions(context: RenderContext<T>): List<EditRenderer<T>> =
        offered(editCandidates(context)) as List<EditRenderer<T>>

    /** The renderer chosen for each [ChoiceKey]; the app persists it. A choice no longer offered is ignored. */
    public var remembered: MutableReactive<Map<ChoiceKey, RendererId>> = Signal(emptyMap())

    /** Whether developer renderers (JSON, hex) are offered. */
    public var offerDeveloperRenderers: Boolean = false

    @Suppress("UNCHECKED_CAST")
    internal fun <T> viewRenderer(context: RenderContext<T>): ViewRenderer<T>? =
        chosen(context, viewCandidates(context)) as ViewRenderer<T>?

    @Suppress("UNCHECKED_CAST")
    internal fun <T> editRenderer(context: RenderContext<T>): EditRenderer<T>? =
        chosen(context, editCandidates(context)) as EditRenderer<T>?

    /** The width [context]'s editor wants, or else its view's. */
    internal fun <T> width(context: RenderContext<T>): Dimension? =
        editRenderer(context)?.width(context, this) ?: viewRenderer(context)?.width(context, this)

    private fun chosen(context: RenderContext<*>, candidates: List<Registration>): Renderer<*>? {
        val choice = remembered.state.get()[choiceKey(context)]
        return offered(candidates).firstOrNull { it.id == choice } ?: defaultOf(candidates)?.renderer
    }

    // A developer renderer is the default only when nothing plain applies, since `anything` (JSON) is always beside it.
    private fun defaultOf(candidates: List<Registration>): Registration? =
        candidates.firstOrNull { it.plain } ?: candidates.firstOrNull { it.renderer.developer }

    private fun offered(candidates: List<Registration>): List<Renderer<*>> {
        val default = defaultOf(candidates) ?: return candidates.filter { it.renderer.alternative }.map { it.renderer }.distinct()
        val level = default.match.specificity
        val plain = candidates.filter { it.plain && (it.match.specificity == level || (it.library && it.match.specificity > level)) }
        val alternatives = candidates.filter { it.renderer.alternative && !it.renderer.developer }
        val developer = if (offerDeveloperRenderers) candidates.filter { it.renderer.developer } else emptyList()
        return (listOf(default) + plain + alternatives + developer).map { it.renderer }.distinct()
    }

    /**
     * The place's candidates, or else its fallback's: the first place in the chain where something plain applies, or
     * else where anything but `anything` applies, or else (warning once) where `anything` does.
     */
    private fun viewCandidates(context: RenderContext<*>): List<Registration> =
        quietViewCandidates(context).also { candidates -> if (candidates.all { it.match == AnythingMatch }) warnUnmatched(context) }

    private fun quietViewCandidates(context: RenderContext<*>): List<Registration> {
        val chain = generateSequence(context.place) { it.fallback }.toList()
        val byPlace = chain.associateWith { candidates(context, viewRegistrations[it].orEmpty(), ignoringNullability = true) }
        val place = chain.firstOrNull { place -> byPlace.getValue(place).any { it.plain && it.match != AnythingMatch } }
            ?: chain.firstOrNull { place -> byPlace.getValue(place).any { it.match != AnythingMatch } }
            ?: chain.firstOrNull { byPlace.getValue(it).isNotEmpty() }
        return place?.let { byPlace.getValue(it) }.orEmpty()
    }

    private fun editCandidates(context: RenderContext<*>): List<Registration> {
        val candidates = candidates(context, editRegistrations, ignoringNullability = false)
        if (candidates.all { it.match == AnythingMatch }) warnUnmatched(context)
        return candidates
    }

    @Suppress("UNCHECKED_CAST")
    private fun candidates(context: RenderContext<*>, registrations: List<Registration>, ignoringNullability: Boolean): List<Registration> =
        // Reversed so that, the sort being stable, a later registration comes first among equals.
        registrations.asReversed()
            .filter { registration ->
                (registration.within == null || registration.within.isSatisfiedBy(context.enclosing)) &&
                    registration.match.accepts(context, ignoringNullability) &&
                    (registration.renderer as Renderer<Any?>).fits(context as RenderContext<Any?>, this)
            }
            .sortedWith(compareBy({ it.within == null }, { it.match.specificity }))

    private fun warnUnmatched(context: RenderContext<*>) {
        val type = context.serializer.descriptor.serialName
        val field = context.location?.path?.fields?.joinToString(".") { it.name }
        if (warnedUnmatched.add("$type $field")) {
            println("WARN: No renderer matches $type${field?.let { " at $it" } ?: ""}, so it is drawn by a catch-all renderer.")
        }
    }

    /**
     * The renderers registered by place for [context], as one legacy renderer, when they can both view and edit it.
     * Asked quietly, as drawing warns.
     */
    @Suppress("UNCHECKED_CAST")
    private fun <T> bridged(context: RenderContext<T>): LegacyRenderer<T>? {
        val views = quietViewCandidates(context)
        val edits = candidates(context, editRegistrations, ignoringNullability = false)
        val viewer = chosen(context, views) as ViewRenderer<T>? ?: return null
        val editor = chosen(context, edits) as EditRenderer<T>? ?: return null
        return PlacesBridge(viewer, editor)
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

    internal fun <R> visibility(location: FieldLocation<R>): Reactive<FieldVisibility> = visibility(location.record, location.path)

    /** [visibility] of [path] on a record that is saved as [saved]. */
    internal fun <T> savedVisibility(saved: Reactive<T>, path: AnyOptic<T>): Reactive<FieldVisibility> {
        val byRules = savedRulesVisibility(path)
        if (byRules == FieldVisibility.HIDDEN) return Constant(byRules)
        // Reads only the saved value, so typing into a draft doesn't recalculate; remember skips unchanged results.
        return remember {
            val saved = saved()
            val permissions = permissionsAt(saved, path) ?: return@remember byRules
            if (permissions.state { !it.ready }) return@remember minOf(byRules, FieldVisibility.READ)
            visibilityUnder(permissions(), byRules, saved, path)
        }
    }

    /** [savedVisibility] of [path] on [saved], once the type's permissions have loaded: for reading records outside a screen. */
    internal suspend fun <T> loadedVisibility(saved: T, path: AnyOptic<T>): FieldVisibility {
        val byRules = savedRulesVisibility(path)
        if (byRules == FieldVisibility.HIDDEN) return byRules
        val permissions = permissionsAt(saved, path) ?: return byRules
        return visibilityUnder(permissions.awaitOnce(), byRules, saved, path)
    }

    private fun savedRulesVisibility(path: AnyOptic<*>): FieldVisibility {
        val byAnnotation = annotationVisibility(path)
        val isOwnId = path.fields.singleOrNull()?.name == "_id"
        return if (isOwnId && !savedIdsEditable) minOf(byAnnotation, FieldVisibility.READ) else byAnnotation
    }

    // Not knowing the permissions leaves a field as it is while they load: read-only.
    private fun <T> visibilityUnder(permissions: Result<ModelPermissions<*>>, byRules: FieldVisibility, saved: T, path: AnyOptic<T>): FieldVisibility {
        @Suppress("UNCHECKED_CAST")
        val loaded = permissions.getOrNull() as ModelPermissions<T>? ?: return minOf(byRules, FieldVisibility.READ)
        val byPermissions = try {
            loaded.fieldVisibility(saved, path)
        } catch (e: Exception) {
            println("WARN: Could not apply permissions to ${path.fields.joinToString(".") { it.name }}, so it is read-only. $e")
            FieldVisibility.READ
        }
        return minOf(byRules, byPermissions)
    }

    /**
     * Whether [record]'s type's permissions couldn't be loaded, so its fields are read-only and a value the server masks
     * shows its placeholder.  [path] is any path of the record, which names its type.
     */
    internal fun <T> permissionsFailed(record: Reactive<T>, path: AnyOptic<T>): Reactive<Boolean> {
        if (record !is Draft<*>) return Constant(false)
        return remember { permissionsAt(record.published(), path)?.invoke()?.isFailure == true }
    }

    /**
     * Whether the server would let [location]'s field be assigned [value] as a whole, as "Add" and "Remove" do, which
     * every rule below the field applies to as well (see [mayAssign]).  Always on a record being created; never while the
     * permissions load or when they can't be loaded.
     */
    internal fun <R> mayAssignAt(location: FieldLocation<R>, value: ReactiveContext.() -> Any?): Reactive<Boolean> {
        @Suppress("UNCHECKED_CAST")
        val record = location.record as? Draft<R> ?: return Constant(true)
        val path = location.path
        return remember {
            val saved = record.published()
            val permissions = permissionsAt(saved, path) ?: return@remember true
            if (permissions.state { !it.ready }) return@remember false
            @Suppress("UNCHECKED_CAST")
            val loaded = permissions().getOrNull() as ModelPermissions<R>? ?: return@remember false
            try {
                loaded.mayAssign(saved, path, value())
            } catch (e: Exception) {
                println("WARN: Could not check whether ${path.fields.joinToString(".") { it.name }} may be assigned, so it can't be added or removed. $e")
                false
            }
        }
    }

    /**
     * Why [record]'s value at [path] can't be saved by the type's update restrictions (see [limitedToIssue]), or null.
     * Only a saved record, a [Draft], has restrictions; nothing is reported while its permissions load.
     */
    internal fun <T> limitedToIssueAt(location: FieldLocation<T>): Reactive<String?> {
        val record = location.record
        val path = location.path
        if (record !is Draft<*>) return Constant(null)
        @Suppress("UNCHECKED_CAST")
        val published = (record as Draft<T>).published
        return remember {
            val saved = published()
            val permissions = permissionsAt(saved, path) ?: return@remember null
            if (permissions.state { !it.ready }) return@remember null
            @Suppress("UNCHECKED_CAST")
            val loaded = permissions().getOrNull() as ModelPermissions<T>? ?: return@remember null
            try {
                loaded.limitedToIssue(saved, record(), path)
            } catch (e: Exception) {
                println("WARN: Could not check the update restrictions on ${path.fields.joinToString(".") { it.name }}. $e")
                null
            }
        }
    }

    // Every field of a record asks about the same value after each change, so the last answer is kept: one validation
    // per change rather than one per field.
    private var lastValidated: Triple<KSerializer<*>, Any?, Map<String, String>>? = null

    /** [validators]' issues with [value], keyed by dotted path; none, with a warning, when they can't be checked. */
    internal fun <T> annotationIssues(serializer: KSerializer<T>, value: T): Map<String, String> {
        lastValidated?.let { (lastSerializer, lastValue, issues) -> if (lastSerializer == serializer && lastValue === value) return issues }
        val issues = try {
            validators.validateSkipSuspending(serializer, value)
        } catch (e: Exception) {
            println("WARN: Could not check the annotations of ${serializer.descriptor.serialName}. $e")
            emptyMap()
        }
        lastValidated = Triple(serializer, value, issues)
        return issues
    }

    /** The permissions of the type that [path] starts at, which [saved] is; null when that type has none. */
    @OptIn(InternalSerializationApi::class)
    private fun permissionsAt(saved: Any?, path: AnyOptic<*>): Reactive<Result<ModelPermissions<*>>>? {
        val typeName = (path.fields.firstOrNull() as? Field.Generated<*, *>)?.parent?.descriptor?.serialName
            ?: (saved as? VirtualInstance)?.type?.descriptor?.serialName
            ?: return null
        return permissionsByType.getOrPut(typeName) {
            val info = typeInfo(typeName) ?: return null
            AppScope.asyncReactive {
                try {
                    Result.success(info.permissions())
                } catch (e: Throwable) {
                    // Only this load being cancelled may leave the result unset.  Anything else the lambda throws, even
                    // a Throwable like ReactiveLoading or a CancellationException of its own like a timeout, is a
                    // failure; let through, it would leave the permissions loading forever, silently.
                    currentCoroutineContext().ensureActive()
                    println("WARN: Could not load the permissions of $typeName, so its fields are read-only. $e")
                    Result.failure(e)
                }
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
    public fun <T> selectAll(context: RenderContext<T>): List<LegacyRenderer<T>> {
        return listOfNotNull(bridged(context)) + renderers
            .filter { (selector, _) -> selector.matches(context) }
            .map { (_, renderer) -> renderer as LegacyRenderer<T> }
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
    public fun <T> selectWithOverride(context: RenderContext<T>): LegacyRenderer<T> {
        if (!enableRendererSwitching) return select(context)
        val key = selectionKey(context)
        return rendererSelections[key] as? LegacyRenderer<T> ?: select(context)
    }

    /**
     * Register a renderer with its matching selector.
     *
     * Renderers are evaluated in the order that produces highest priority for each context.
     * Multiple renderers can match; the one with highest [LegacyRenderer.priority] wins.
     */
    public fun <T> register(selector: Selector, renderer: LegacyRenderer<T>) {
        renderers.add(selector to renderer)
    }

    /**
     * Get all registered renderers with their selectors.
     *
     * Useful for debugging/testing to see what renderers are available.
     */
    public val allRenderers: List<Pair<Selector, LegacyRenderer<*>>>
        get() = renderers.toList()

    /**
     * Select the best renderer for the given context.
     *
     * Filters by [Selector.matches], then picks the highest [LegacyRenderer.priority].
     *
     * @throws IllegalStateException if no renderer matches
     */
    @Suppress("UNCHECKED_CAST")
    public fun <T> select(context: RenderContext<T>): LegacyRenderer<T> {
        return bridged(context) ?: renderers
            .filter { (selector, _) -> selector.matches(context) }
            .maxByOrNull { (_, renderer) ->
                (renderer as LegacyRenderer<T>).priority(context, this)
            }
            ?.second as? LegacyRenderer<T>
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
    public fun <T> form(context: RenderContext<T>, value: MutableValidated<T>): ElementWriter.CanAddTheme.() -> Unit {
        val editor = editRenderer(context) ?: error("Nothing edits ${context.serializer.descriptor.serialName}; was defaults() called?")
        return {
            val writer = this
            with(this@FormModule) { with(editor) { writer.edit(context, value) } }
        }
    }

    /**
     * Render a read-only view of the value, by the renderer for the value that isn't null; a null reads as that
     * renderer's [ViewRenderer.empty], or else as a dash in a line and "Not set" anywhere else.
     */
    @Suppress("UNCHECKED_CAST")
    public fun <T> view(context: RenderContext<T>, value: Reactive<T>): ElementWriter.CanAddTheme.() -> Unit {
        val shown = context.notNull()
        val viewer = viewRenderer(shown) ?: error("Nothing views ${context.serializer.descriptor.serialName}; was defaults() called?")
        val draw: ElementWriter.CanAddTheme.(Reactive<Any?>) -> Unit = { present ->
            val writer = this
            with(this@FormModule) { with(viewer) { writer.view(shown, present) } }
        }
        if (!context.serializer.descriptor.isNullable) return { draw(value) }
        return {
            swapView {
                swapping(current = { value() == null }) { absent ->
                    if (absent) text(viewer.absentText(shown))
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
    @Suppress("UNCHECKED_CAST")
    internal suspend fun <T> exportTexts(context: RenderContext<T>, values: List<T>): List<String> {
        val line = context.notNull().copy(place = Place.Line)
        val viewer = viewRenderer(line) ?: error("Nothing views ${context.serializer.descriptor.serialName}; was defaults() called?")
        val texts = viewer.exportTexts(line, values.filterNotNull(), this).iterator()
        return values.map { if (it == null) "" else texts.next() }
    }

    /**
     * Whether a plain editor other than the record's fields takes [context], such as a coordinate's, a date range's or
     * a sealed class's own editor.
     */
    @Suppress("UNCHECKED_CAST")
    internal fun hasOwnEditor(context: RenderContext<*>): Boolean = editRegistrations.any { registration ->
        registration.renderer !is Fields && registration.match != AnythingMatch && registration.plain &&
            (registration.within == null || registration.within.isSatisfiedBy(context.enclosing)) &&
            registration.match.accepts(context, ignoringNullability = false) &&
            (registration.renderer as Renderer<Any?>).fits(context as RenderContext<Any?>, this)
    }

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
     * This is used by [LegacyRenderer.cellForm] default implementation. Renderers for primitive
     * types should override cellForm to provide inline editing instead.
     */
    public fun <T> defaultCellForm(
        context: RenderContext<T>,
        value: MutableReactive<T>,
        renderer: LegacyRenderer<T>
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

    // ===== Labeled Form/View with Switcher =====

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
                    if (absent) fieldWithoutBorder(label, description) { subtext("Not set") } else labeled()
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
