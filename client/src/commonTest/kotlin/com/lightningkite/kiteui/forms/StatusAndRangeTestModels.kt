package com.lightningkite.kiteui.forms

import com.lightningkite.services.data.AdminHidden
import com.lightningkite.services.data.ClosedLocalDateRange
import com.lightningkite.services.data.OngoingLocalDateRange
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.data.Status
import com.lightningkite.services.database.HasId
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Serializable
enum class StatusTestStage { Draft, InReview, Published }

@Serializable
@JvmInline
value class StatusTestCode(val code: String)

@Queryable
data class StatusTestRecord(
    override val _id: Uuid = Uuid.random(),
    @Status val stage: StatusTestStage = StatusTestStage.Draft,
    @Status val stageBefore: StatusTestStage? = null,
    @Status val featured: Boolean = false,
    @Status val archivedAt: Instant? = null,
    @Status @AdminHidden val flagged: Boolean = false,
    @Status val title: String = "",
    val notStatus: Boolean = true,
    val code: StatusTestCode? = null,
    val employed: OngoingLocalDateRange = OngoingLocalDateRange(LocalDate(2026, 12, 4)),
    val season: ClosedLocalDateRange = ClosedLocalDateRange(LocalDate(2026, 6, 1), LocalDate(2026, 8, 31)),
    val trial: OngoingLocalDateRange? = null,
    @Status val contract: ClosedLocalDateRange? = null,
) : HasId<Uuid>
