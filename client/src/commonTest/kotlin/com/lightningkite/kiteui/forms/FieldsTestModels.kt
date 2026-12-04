package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.AdminHidden
import com.lightningkite.services.data.AdminViewOnly
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.database.HasId
import kotlin.uuid.Uuid

@Queryable
data class FieldsTestAddress(
    val city: String = "",
    val street: String = "",
    @AdminHidden val gateCode: String = "",
)

@Queryable
data class FieldsTestRacer(
    override val _id: Uuid = Uuid.random(),
    val bib: Int = 0,
    val name: String = "",
    @AdminViewOnly val club: String = "",
    @AdminHidden val notes: String = "",
    val address: FieldsTestAddress? = null,
    @AdminHidden val previousAddress: FieldsTestAddress = FieldsTestAddress(),
) : HasId<Uuid>
