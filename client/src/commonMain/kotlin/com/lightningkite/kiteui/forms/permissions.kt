package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.UpdateRestrictions
import com.lightningkite.services.database.affectsPaths
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.database.optics.coerceToOptic
import com.lightningkite.services.database.optics.fields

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
    return "Must be: " + broken.joinToString(" and ") { it.limitedTo.simplifyForReading().friendly() }
}
