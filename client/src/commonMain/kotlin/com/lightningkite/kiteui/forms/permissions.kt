package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.UpdateRestrictions
import com.lightningkite.services.database.affectsPaths
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.fields

/**
 * HIDDEN when the read mask hides the field on [saved]; READ when the record or the field may not be
 * updated; otherwise EDIT. While creating ([saved] null) every field is EDIT.
 * Only rules on the field or on a field containing it apply, since forms save each changed field on its own.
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
