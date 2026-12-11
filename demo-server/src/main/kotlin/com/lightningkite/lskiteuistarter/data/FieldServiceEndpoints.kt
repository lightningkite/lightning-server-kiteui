package com.lightningkite.lskiteuistarter.data

import com.lightningkite.lightningserver.auth.require
import com.lightningkite.lightningserver.definition.builder.ServerBuilder
import com.lightningkite.lightningserver.typed.ModelRestEndpoints
import com.lightningkite.lightningserver.typed.auth
import com.lightningkite.lightningserver.typed.modelInfo
import com.lightningkite.lightningserver.typed.startupOnce
import com.lightningkite.lskiteuistarter.*
import com.lightningkite.lskiteuistarter.UserAuth.RoleCache.userRole
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.inside
import com.lightningkite.services.database.or
import com.lightningkite.services.database.updateRestrictions
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

// The study-6 models (fieldService.kt in demo-shared).  Each collection starts with a few records from
// resources/seed, inserted once per database.

private fun <T> seedRecords(model: String, serializer: KSerializer<T>): List<T> {
    val text = object {}.javaClass.getResource("/seed/$model.json")?.readText() ?: error("No seed records for $model")
    return Json.decodeFromString(ListSerializer(serializer), text)
}

object CustomerEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "Customer",
        permissions = {
            val admin: Condition<Customer> = Condition(auth.userRole() >= UserRole.Admin)
            ModelPermissions(
                create = Condition.Always,
                read = Condition.Always,
                update = Condition.Always,
                updateRestrictions = updateRestrictions {
                    it.taxExempt requires admin
                    it.taxExemptCertificate requires admin
                    it.accountManager requires admin
                    it.createdAt.cannotBeModified()
                },
                delete = admin,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)
    val seed = path.path("seed") bind startupOnce(Server.database) {
        info.table().insert(seedRecords("Customer", Customer.serializer()))
    }
}

object InvoiceEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "Invoice",
        permissions = {
            val admin: Condition<Invoice> = Condition(auth.userRole() >= UserRole.Admin)
            ModelPermissions(
                create = Condition.Always,
                read = Condition.Always,
                update = admin or Condition { it.status eq InvoiceStatus.Draft },
                updateRestrictions = updateRestrictions {
                    it.number.cannotBeModified()
                    it.discount requires admin
                    it.status requires admin
                    it.customerName.cannotBeModified()
                    it.subtotal.cannotBeModified()
                    it.tax.cannotBeModified()
                    it.total.cannotBeModified()
                    it.amountPaid.cannotBeModified()
                    it.sentAt.cannotBeModified()
                    it.paidAt.cannotBeModified()
                    it.createdAt.cannotBeModified()
                    it.updatedAt.cannotBeModified()
                },
                delete = admin,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)
    val seed = path.path("seed") bind startupOnce(Server.database) {
        info.table().insert(seedRecords("Invoice", Invoice.serializer()))
    }
}

object ServiceScheduleEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "ServiceSchedule",
        permissions = {
            val admin: Condition<ServiceSchedule> = Condition(auth.userRole() >= UserRole.Admin)
            ModelPermissions(
                create = Condition.Always,
                read = Condition.Always,
                update = Condition.Always,
                updateRestrictions = updateRestrictions {
                    it.pricePerVisit requires admin
                    it.billing requires admin
                    it.customerName.cannotBeModified()
                    it.createdAt.cannotBeModified()
                },
                delete = admin,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)
    val seed = path.path("seed") bind startupOnce(Server.database) {
        info.table().insert(seedRecords("ServiceSchedule", ServiceSchedule.serializer()))
    }
}

object WorkOrderEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "WorkOrder",
        permissions = {
            val admin: Condition<WorkOrder> = Condition(auth.userRole() >= UserRole.Admin)
            ModelPermissions(
                create = Condition.Always,
                read = Condition.Always,
                update = Condition.Always,
                updateRestrictions = updateRestrictions {
                    it.number.cannotBeModified()
                    it.quotedPrice requires admin
                    it.invoice requires admin
                    it.cancelled requires admin
                    it.customerName.cannotBeModified()
                    it.createdAt.cannotBeModified()
                    it.updatedAt.cannotBeModified()
                    it.version.cannotBeModified()
                },
                delete = admin,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)
    val seed = path.path("seed") bind startupOnce(Server.database) {
        info.table().insert(seedRecords("WorkOrder", WorkOrder.serializer()))
    }
}

object ArticleEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "Article",
        permissions = {
            val admin: Condition<Article> = Condition(auth.userRole() >= UserRole.Admin)
            ModelPermissions(
                create = Condition.Always,
                read = Condition.Always,
                update = Condition.Always,
                updateRestrictions = updateRestrictions {
                    // Staff may only move an article between draft and review.
                    it.status.requires(admin) { it inside setOf(ArticleStatus.Draft, ArticleStatus.InReview) }
                    it.featured requires admin
                    it.author requires admin
                    it.authorName.cannotBeModified()
                    it.publishedAt.cannotBeModified()
                    it.createdAt.cannotBeModified()
                    it.updatedAt.cannotBeModified()
                },
                delete = admin,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)
    val seed = path.path("seed") bind startupOnce(Server.database) {
        info.table().insert(seedRecords("Article", Article.serializer()))
    }
}

object BusinessSettingsEndpoints : ServerBuilder() {
    val info = Server.database.modelInfo(
        auth = UserAuth.require(),
        tableName = "BusinessSettings",
        permissions = {
            val admin: Condition<BusinessSettings> = Condition(auth.userRole() >= UserRole.Admin)
            val root: Condition<BusinessSettings> = Condition(auth.userRole() >= UserRole.Root)
            ModelPermissions(
                create = admin,
                read = Condition.Always,
                update = admin,
                updateRestrictions = updateRestrictions {
                    it.invoicePrefix requires root
                    it.nextInvoiceNumber requires root
                    it.updatedAt.cannotBeModified()
                    it.updatedBy.cannotBeModified()
                },
                delete = Condition.Never,
            )
        },
    )
    val rest = path include ModelRestEndpoints(info)
    val seed = path.path("seed") bind startupOnce(Server.database) {
        info.table().insert(seedRecords("BusinessSettings", BusinessSettings.serializer()))
    }
}
