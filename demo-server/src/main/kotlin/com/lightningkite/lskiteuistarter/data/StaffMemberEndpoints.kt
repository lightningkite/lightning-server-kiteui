package com.lightningkite.lskiteuistarter.data

import com.lightningkite.lightningserver.auth.id
import com.lightningkite.lightningserver.auth.require
import com.lightningkite.lightningserver.NotFoundException
import com.lightningkite.lightningserver.definition.builder.ServerBuilder
import com.lightningkite.lightningserver.http.post
import com.lightningkite.lightningserver.pathing.arg1
import com.lightningkite.lightningserver.typed.ApiHttpHandler
import com.lightningkite.lightningserver.typed.ModelRestEndpoints
import com.lightningkite.lightningserver.typed.auth
import com.lightningkite.lightningserver.typed.modelInfo
import com.lightningkite.lskiteuistarter.*
import com.lightningkite.lskiteuistarter.UserAuth.RoleCache.userRole
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.get
import com.lightningkite.services.database.insertOne
import com.lightningkite.services.database.gte
import com.lightningkite.services.database.mask
import com.lightningkite.services.database.or
import com.lightningkite.services.database.optics.notNull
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
                    it.emergencyContact.notNull.verified requires admin
                },
                delete = admin,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)

    /** Takes the typed ID in its path, which is all the admin needs to offer it on a staff member's page. */
    val addWelcomeNote = path.arg<StaffMember.ID>("id").path("welcome-note").post bind ApiHttpHandler(
        summary = "Add Welcome Note",
        description = "Adds a note welcoming this staff member.",
        auth = UserAuth.require(),
        implementation = { _: Unit ->
            val staff = info.table().get(request.arg1) ?: throw NotFoundException()
            StaffNoteEndpoints.info.table().insertOne(StaffNote(staff = staff._id, text = "Welcome aboard, ${staff.name}!"))
        }
    )
}

object StaffNoteEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "StaffNote",
        permissions = {
            ModelPermissions(all = Condition.Always, updateRestriction = updateRestrictions<StaffNote> { it.createdAt.cannotBeModified() })
        },
    )
    val rest = path include ModelRestEndpoints(info)
}
