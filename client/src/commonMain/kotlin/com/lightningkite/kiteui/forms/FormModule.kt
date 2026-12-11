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
import com.lightningkite.services.data.FloatRange
import com.lightningkite.services.data.IntegerRange
import com.lightningkite.services.data.MaxLength
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Where renderers are registered by [Place] and chosen for a [RenderContext], with what the forms need to know about
 * the app: its model [types], file uploads, field visibility.
 *
 * ```kotlin
 * val module = FormModule().apply {
 *     defaults()
 *     register(TypeMatch.exactly(Rating.serializer()), Place.Line, Stars)
 * }
 * with(module) { field(task, Task.summary) }
 * ```
 */
public class FormModule {

    // ===== External Service Configuration =====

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

    // ===== Renderer places =====

    internal class Registration(
        val match: TypeMatch<*>,
        val renderer: Renderer<*>,
        val within: Enclosure?,
        val library: Boolean,
    ) {
        val plain: Boolean get() = !renderer.alternative && !renderer.developer
    }

    internal val viewRegistrations = mutableMapOf<Place, MutableList<Registration>>()
    internal val editRegistrations = mutableListOf<Registration>()

    internal var registeringLibrary: Boolean = false
    internal val warnedUnmatched: MutableSet<String> = mutableSetOf()
    internal val warnedUnknownOwners: MutableSet<String> = mutableSetOf()

    // Worked out once per type: a table asks for its title on every row.
    private val descriptions = HashMap<KSerializer<*>, RecordDescription<*>>()

    @Suppress("UNCHECKED_CAST")
    internal fun <T> describe(serializer: KSerializer<T>): RecordDescription<T> =
        descriptions.getOrPut(serializer) { describeSchema(serializer) } as RecordDescription<T>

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
        offered(viewCandidates(context).registrations) as List<ViewRenderer<T>>

    /** The default first, then alternatives, then developer ones if allowed. */
    @Suppress("UNCHECKED_CAST")
    public fun <T> editOptions(context: RenderContext<T>): List<EditRenderer<T>> =
        offered(editCandidates(context)) as List<EditRenderer<T>>

    /** The renderer chosen for each [ChoiceKey]; the app persists it. A choice no longer offered is ignored. */
    public var remembered: MutableReactive<Map<ChoiceKey, RendererId>> = Signal(emptyMap())

    /** Whether developer renderers (JSON, hex) are offered, and a single value's renderer may be chosen (see [rendererMenu]). */
    public var offerDeveloperRenderers: Boolean = false

    /** The renderer [view] draws [context] with, changing when [rendererMenu] chooses another. */
    public fun <T> chosen(context: RenderContext<T>): Reactive<ViewRenderer<T>> = remember {
        remembered()
        @Suppress("UNCHECKED_CAST")
        viewRenderer(context.notNull()) as ViewRenderer<T>
    }

    internal fun <T> viewRenderer(context: RenderContext<T>): ViewRenderer<T> = viewRenderer(context, viewCandidates(context))

    // Where nothing is registered at all (defaults() wasn't called, or a place it never reaches), JSON shows what is
    // there rather than nothing, and the warning says so.
    @Suppress("UNCHECKED_CAST")
    private fun <T> viewRenderer(context: RenderContext<T>, candidates: ViewCandidates): ViewRenderer<T> {
        chosen(context, candidates.registrations)?.let { return it as ViewRenderer<T> }
        val type = context.serializer.descriptor.serialName
        warnOnce("view $type ${context.place}", "Nothing is registered to view $type at ${context.place} or the places it falls back to, so it is drawn as JSON. Was defaults() called?")
        return JsonText as ViewRenderer<T>
    }

    @Suppress("UNCHECKED_CAST")
    internal fun <T> editRenderer(context: RenderContext<T>): EditRenderer<T> {
        chosen(context, editCandidates(context))?.let { return it as EditRenderer<T> }
        val type = context.serializer.descriptor.serialName
        warnOnce("edit $type", "Nothing is registered to edit $type, so it is edited as JSON. Was defaults() called?")
        return JsonText as EditRenderer<T>
    }

    /** The width [context]'s editor wants; null for the whole width.  A view's width is for a table column. */
    internal fun <T> width(context: RenderContext<T>): Dimension? = editRenderer(context).width(context, this)

    // The default; or where only alternatives apply, the first of them.
    private fun chosen(context: RenderContext<*>, candidates: List<Registration>): Renderer<*>? {
        val choice = remembered.state.get()[choiceKey(context)]
        val offered = offered(candidates)
        return offered.firstOrNull { it.id == choice } ?: defaultOf(candidates)?.renderer ?: offered.firstOrNull()
    }

    // A developer renderer is the default only when nothing plain applies, since `TypeMatch.anything` (JSON) is always beside it.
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

    /** The registrations a view is chosen from, and the place they are registered at, which may be a fallback. */
    internal class ViewCandidates(val place: Place, val registrations: List<Registration>)

    /**
     * The place's candidates, or else its fallback's: the first place in the chain where something plain applies, or
     * else where anything but [TypeMatch.anything] applies, or else (warning once) where it does.
     */
    private fun viewCandidates(context: RenderContext<*>): ViewCandidates =
        quietViewCandidates(context).also { found -> warnIfOnlyAnything(context, found.registrations) }

    private fun quietViewCandidates(context: RenderContext<*>): ViewCandidates {
        val chain = generateSequence(context.place) { it.fallback }.toList()
        val byPlace = chain.associateWith { candidates(context, viewRegistrations[it].orEmpty(), ignoringNullability = true) }
        val place = chain.firstOrNull { place -> byPlace.getValue(place).any { it.plain && it.match != AnythingMatch } }
            ?: chain.firstOrNull { place -> byPlace.getValue(place).any { it.match != AnythingMatch } }
            ?: chain.firstOrNull { byPlace.getValue(it).isNotEmpty() }
            ?: return ViewCandidates(context.place, emptyList())
        return ViewCandidates(place, byPlace.getValue(place))
    }

    private fun editCandidates(context: RenderContext<*>): List<Registration> {
        val candidates = candidates(context, editRegistrations, ignoringNullability = false)
        warnIfOnlyAnything(context, candidates)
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

    private fun warnIfOnlyAnything(context: RenderContext<*>, candidates: List<Registration>) {
        if (candidates.isEmpty() || candidates.any { it.match != AnythingMatch }) return
        val type = context.serializer.descriptor.serialName
        val field = context.location?.path?.fields?.joinToString(".") { it.name }
        warnOnce("$type $field", "No renderer matches $type${field?.let { " at $it" } ?: ""}, so it is drawn by a catch-all renderer.")
    }

    private fun warnOnce(key: String, message: String) {
        if (warnedUnmatched.add(key)) println("WARN: $message")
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

    /** [visibility] by the annotations and the saved-`_id` rule alone, known without loading the permissions. */
    internal fun <R> rulesVisibility(location: FieldLocation<R>): FieldVisibility =
        if (location.record is Draft<*>) savedRulesVisibility(location.path) else annotationVisibility(location.path)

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

    // ===== Rendering Entry Points =====

    /**
     * Render an editable form for the value.
     */
    public fun <T> form(context: RenderContext<T>, value: MutableValidated<T>): ElementWriter.CanAddTheme.() -> Unit {
        val editor = editRenderer(context)
        val inside = context.copy(enclosing = context.enclosing + Enclosure(context.place, editor.id))
        return {
            val writer = this
            with(this@FormModule) { with(editor) { writer.edit(inside, value) } }
        }
    }

    /**
     * Render a read-only view of the value, by the renderer for the value that isn't null; an absent value (see
     * [isAbsent]) reads as that renderer's [ViewRenderer.empty], or else as a dash in a line and "Not set" anywhere else.
     */
    @Suppress("UNCHECKED_CAST")
    public fun <T> view(context: RenderContext<T>, value: Reactive<T>): ElementWriter.CanAddTheme.() -> Unit {
        val shown = context.notNull()
        val candidates = viewCandidates(shown)
        return view(context, value, viewRenderer(shown, candidates), candidates.place)
    }

    /** Where [options] for [context] are registered, which may be a fallback of its place. */
    internal fun drawnAt(context: RenderContext<*>): Place = viewCandidates(context.notNull()).place

    /** [view] by [viewer], a renderer offered for the not-null [context] at [drawnAt], such as a table column's choice. */
    @Suppress("UNCHECKED_CAST")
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

    // Whether a plain editor other than the record's fields takes [context], such as a coordinate's, a date range's or
    // a sealed class's own editor: the one statement of "a single value, though a class", which the record's renderers
    // read. It asks the registrations because an app makes a type single-valued just by registering an editor for it.
    @Suppress("UNCHECKED_CAST")
    internal fun hasOwnEditor(context: RenderContext<*>): Boolean = editRegistrations.any { registration ->
        registration.renderer !is Fields && registration.match != AnythingMatch && registration.plain &&
            (registration.within == null || registration.within.isSatisfiedBy(context.enclosing)) &&
            registration.match.accepts(context, ignoringNullability = false) &&
            (registration.renderer as Renderer<Any?>).fits(context as RenderContext<Any?>, this)
    }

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
