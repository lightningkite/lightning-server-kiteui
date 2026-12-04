package com.lightningkite.lskiteuistarter.data

import com.lightningkite.lightningserver.auth.id
import com.lightningkite.lightningserver.auth.require
import com.lightningkite.lightningserver.definition.builder.ServerBuilder
import com.lightningkite.lightningserver.typed.ModelRestEndpoints
import com.lightningkite.lightningserver.typed.auth
import com.lightningkite.lightningserver.typed.modelInfo
import com.lightningkite.lskiteuistarter.*
import com.lightningkite.lskiteuistarter.UserAuth.RoleCache.userRole
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.gte
import com.lightningkite.services.database.mask
import com.lightningkite.services.database.or
import com.lightningkite.services.database.updateRestrictions

object StaffMemberEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "StaffMember",
        permissions = {
            val admin: Condition<StaffMember> = Condition(auth.userRole() >= UserRole.Admin)
            val self = Condition<StaffMember> { it.user eq auth.id }
            ModelPermissions(
                create = admin,
                read = Condition.Always,
                readMask = mask { it.salary.mask(0, unless = admin) },
                update = admin or self,
                updateRestrictions = updateRestrictions {
                    it.badge.cannotBeModified()
                    it.salary requires admin
                    it.salary.mustBe { it gte 0 }
                    it.user requires admin
                },
                delete = admin,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)
}
