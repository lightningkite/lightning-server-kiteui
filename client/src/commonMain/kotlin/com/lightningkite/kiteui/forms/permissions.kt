package com.lightningkite.kiteui.forms

import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.AppScope
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.asyncReactive
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.UpdateRestrictions
import com.lightningkite.services.database.VirtualInstance
import com.lightningkite.services.database.affectsPaths
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.coerceToOptic
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.serializableAnnotations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer

/**
 * HIDDEN when the read mask hides the field on [saved]; READ when the record or the field may not be
 * updated; otherwise EDIT. While creating ([saved] null) every field is EDIT.
 * Only rules on the field or on a field containing it apply, since forms save each changed field on its own.
 * Rules are judged on [saved] as the server returned it, already masked, so a rule reading a masked field sees its placeholder.
 */
public fun <T> ModelPermissions<T>.fieldVisibility(saved: T?, path: AnyOptic<T>): FieldVisibility {
    if (saved == null) return FieldVisibility.EDIT
    val fields = path.fields
    fun isAtOrAbove(rule: List<*>) = fields.take(rule.size) == rule

    val hidingMasks = readMask.pairs.filter { (_, masking) -> masking.affectsPaths().any { isAtOrAbove(it) } }
    if (hidingMasks.any { (unless, _) -> !unless(saved) }) return FieldVisibility.HIDDEN
    if (!update(saved)) return FieldVisibility.READ

    val rulesAtOrAbove = updateRestrictions.fields.filter { isAtOrAbove(it.property.fields) }
    if (rulesAtOrAbove.any { !it.requires(saved) }) return FieldVisibility.READ
    // A container stays editable when the whitelist allows any field inside it; those fields then decide for themselves.
    val whitelisted = updateRestrictions.fields.any {
        val rule = it.property.fields
        rule.take(fields.size) == fields.take(rule.size)
    }
    if (updateRestrictions.mode == UpdateRestrictions.Mode.Whitelist && !whitelisted) return FieldVisibility.READ
    return FieldVisibility.EDIT
}

/**
 * Whether the server would accept assigning [value] to [path] of [saved] as a whole, as "Add" and "Remove" on a nullable
 * section do: unlike [fieldVisibility], every rule below [path] applies too.  Always while creating ([saved] null).
 */
internal fun <T> ModelPermissions<T>.mayAssign(saved: T?, path: AnyOptic<T>, value: Any?): Boolean {
    if (saved == null) return true
    @Suppress("UNCHECKED_CAST")
    return allowed((path.coerceToOptic() as Optic<T, Any?>).mapModification(Modification.Assign(value)))(saved)
}

/**
 * Why the server would refuse saving [edited]'s value at [path] over [saved]: the [UpdateRestrictions.Part.limitedTo]
 * of rules on the field or a field containing it that [edited] doesn't meet.  Null when it would accept it, including
 * when the value is unchanged, since a save sends only what changed.
 */
internal fun <T> ModelPermissions<T>.limitedToIssue(saved: T, edited: T, path: AnyOptic<T>): String? {
    if (path.get(saved) == path.get(edited)) return null
    val fields = path.fields
    val broken = updateRestrictions.fields.filter { rule ->
        fields.take(rule.property.fields.size) == rule.property.fields && !rule.limitedTo(edited)
    }
    if (broken.isEmpty()) return null
    return "Must be: " + broken.joinToString(" and ") { it.limitedTo.simplifyForReading().toHumanReadableString() }
}

internal fun <R> FormModule.visibility(location: FieldLocation<R>): Reactive<FieldVisibility> = visibility(location.record, location.path)

/** [FormModule.visibility] of [path] on a record that is saved as [saved]. */
internal fun <T> FormModule.savedVisibility(saved: Reactive<T>, path: AnyOptic<T>): Reactive<FieldVisibility> {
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
internal suspend fun <T> FormModule.loadedVisibility(saved: T, path: AnyOptic<T>): FieldVisibility {
    val byRules = savedRulesVisibility(path)
    if (byRules == FieldVisibility.HIDDEN) return byRules
    val permissions = permissionsAt(saved, path) ?: return byRules
    return visibilityUnder(permissions.awaitOnce(), byRules, saved, path)
}

/** [FormModule.visibility] by the annotations and the saved-`_id` rule alone, known without loading the permissions. */
internal fun <R> FormModule.rulesVisibility(location: FieldLocation<R>): FieldVisibility =
    if (location.record is Draft<*>) savedRulesVisibility(location.path) else annotationVisibility(location.path)

private fun FormModule.savedRulesVisibility(path: AnyOptic<*>): FieldVisibility {
    val byAnnotation = annotationVisibility(path)
    val isOwnId = path.fields.singleOrNull()?.name == "_id"
    return if (isOwnId && !savedIdsEditable) minOf(byAnnotation, FieldVisibility.READ) else byAnnotation
}

/** The most restrictive of [FormModule.visibilitySettings] over every field [path] passes through. */
internal fun FormModule.annotationVisibility(path: AnyOptic<*>): FieldVisibility =
    path.fields
        .flatMap { it.serializableAnnotations + it.serializer.serializableAnnotations }
        .mapNotNull { visibilitySettings[it.fqn] }
        .minOrNull()
        ?: FieldVisibility.EDIT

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
internal fun <T> FormModule.permissionsFailed(record: Reactive<T>, path: AnyOptic<T>): Reactive<Boolean> {
    if (record !is Draft<*>) return Constant(false)
    return remember { permissionsAt(record.published(), path)?.invoke()?.isFailure == true }
}

/**
 * Whether the server would let [location]'s field be assigned [value] as a whole, as "Add" and "Remove" do, which
 * every rule below the field applies to as well (see [mayAssign]).  Always on a record being created; never while the
 * permissions load or when they can't be loaded.
 */
internal fun <R> FormModule.mayAssignAt(location: FieldLocation<R>, value: ReactiveContext.() -> Any?): Reactive<Boolean> {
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
 * Why [location]'s value can't be saved by the type's update restrictions (see [limitedToIssue]), or null.  Only a
 * saved record, a [Draft], has restrictions; nothing is reported while its permissions load.
 */
internal fun <T> FormModule.limitedToIssueAt(location: FieldLocation<T>): Reactive<String?> {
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

/** The permissions of the type that [path] starts at, which [saved] is; null when that type has none. */
@OptIn(InternalSerializationApi::class)
private fun FormModule.permissionsAt(saved: Any?, path: AnyOptic<*>): Reactive<Result<ModelPermissions<*>>>? {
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

/** [FormModule.validators]' issues with [value], keyed by dotted path; none, with a warning, when they can't be checked. */
internal fun <T> FormModule.annotationIssues(serializer: KSerializer<T>, value: T): Map<String, String> {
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
