package com.lightningkite.lskiteuistarter

import com.lightningkite.services.database.optics.*
import com.lightningkite.services.data.*
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.TypedId
import kotlin.jvm.JvmInline
import com.lightningkite.services.files.ServerFile
import kotlinx.datetime.*
import com.lightningkite.services.data.OngoingLocalDateRange
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid


@Serializable
enum class AppPlatform {
    iOS,
    Android,
    Web,
    Desktop,
    ;

    companion object
}

@Queryable
data class AppRelease(
    override val _id: Uuid = Uuid.random(),
    @Group("release") val version: String,
    @Group("release") val platform: AppPlatform?,
    val releaseDate: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault()),
    val requiredUpdate: Boolean,
    val testNestedArrayTwice: List<ObjectWithArray>? =  null
) : HasId<Uuid>

@Serializable
data class ObjectWithArray(
    val array:List<Int>,
    val title: String,
)

@Queryable
data class User(
    override val _id: Uuid = Uuid.random(),
    @Group("identity") val email: EmailAddress,
    @Group("identity") val name: String = "No Name Specified",
    val role: UserRole = UserRole.User,
) : HasId<Uuid> {
    @Queryable
    data class NestedTypeModel(
        override val _id: Uuid = Uuid.random(),
        val name: String = ""
    ) : HasId<Uuid>
}

@Serializable
enum class UserRole {
    NoOne,
    User,
    Admin,
    Developer,
    Root
}

@Queryable
data class FcmToken(
    @MaxLength(160, 142) override val _id: String,
    @Index @References(User::class) val user: Uuid,
//    val active: Boolean = true,
//    val created: Instant = Clock.System.now(),
//    val lastRegisteredAt: Instant = created,
//    val userAgent: String? = null,
    val test: Test?=null
) : HasId<String>


@Serializable
data class Test(
    val fieldOne:String,
    val fieldTwo: Double,
//    val testArray:List<Test> = emptyList()
)

@Queryable
data class SealedPolymorhphicModel(
    override val _id: Uuid = Uuid.random(),
    val title: String = "Test",

    val sealedClassItems:List<SealedClassItem> = emptyList(),
    val header:SealedClassItem?=null

): HasId<Uuid>


@Serializable
sealed class SealedClassItem {
    abstract val id: String
    abstract val description: String

    @Serializable
    data class Paragraph(
        override val id: String ="test",
        override val description: String,
        val text: String,
    ) : SealedClassItem()

    @Serializable
    data class Image(
        override val id: String = "test2",
        val url: String,
        override val description: String,
        ) : SealedClassItem()

    @Serializable
    data class Header(
        override val id: String = "test2",
        override val description: String,
        val header:String = "Header",
        val strenght: Double = 1.0
    ) : SealedClassItem()

    @Serializable
    data class NestedArrayTest(
        override val id: String = "test2",
        override val description: String,

        val nestedItems: List<Test> = emptyList(),
//        val nestedComponents: List<Component> = emptyList()
        ): SealedClassItem()

    @Serializable
    data class NestedObject(
        override val id: String = "test2",
        override val description: String,
        val testObject:Test = Test(
            fieldOne = "test1",
            fieldTwo = 1.0,
        )
    ) : SealedClassItem()
}

/**
 * Backs the forms-engine demo (see demo-apps' `forms` package): a model built to exercise
 * Set, Map, List<ServerFile>, ServerFile?, and a @References foreign key together, so there's
 * one real, persisted fixture that drives uploads, foreign keys, and collection fields through
 * the forms engine end-to-end rather than editing throwaway Signals.
 */
@Queryable
data class Document(
    override val _id: Uuid = Uuid.random(),
    val title: String = "Untitled Document",
    @Description("Free-form labels for filtering and organization.")
    val tags: Set<String> = emptySet(),
    @Description("Arbitrary key-value metadata.")
    val metadata: Map<String, String> = emptyMap(),
    @References(User::class) val owner: Uuid? = null,
    val attachment: ServerFile? = null,
    val attachments: List<ServerFile> = emptyList(),
    val createdAt: Instant = Clock.System.now(),
) : HasId<Uuid>

/**
 * Demonstrates field-level permissions in the admin (see StaffMemberEndpoints): non-admins see every staff member
 * but not their salary, may edit only their own record (but not add, remove or verify its emergency contact), and nobody
 * can change a badge once issued.  The form checks
 * the name's length and that a salary isn't set below zero.
 */
@Queryable
data class StaffMember(
    override val _id: StaffMember.ID = ID(Uuid.random()),
    @Group("badge") @MaxLength(30) val name: String = "",
    @Group("badge") val badge: String = "",
    val salary: Int = 0,
    @References(User::class) val user: Uuid? = null,
    val mailingStreet: String = "",
    @MaxLength(40) val mailingCity: String = "",
    @MaxLength(10) val mailingPostalCode: String = "",
    @Group("employment") @Status val employed: OngoingLocalDateRange = OngoingLocalDateRange(Clock.System.todayIn(TimeZone.currentSystemDefault())),
    @Group("employment") @Status val terminatedAt: Instant? = null,
    val emergencyContact: EmergencyContact? = null,
) : HasId<StaffMember.ID> {
    @Serializable
    @JvmInline
    @References(StaffMember::class)
    value class ID(override val raw: Uuid) : TypedId<Uuid, ID> {
        override fun toString(): String = raw.toString()
    }
}

/** Only an admin marks a contact verified, so a non-admin may edit their contact's details but not add or remove it. */
@Queryable
data class EmergencyContact(
    @MaxLength(60) val name: String = "",
    @MaxLength(30) val relationship: String = "",
    @MaxLength(20) val phone: String = "",
    val email: EmailAddress? = null,
    val verified: Boolean = false,
)

/** A note on a staff member.  The typed [staff] reference alone lists notes on the staff member's page; @Reverse only names them. */
@Queryable
data class StaffNote(
    override val _id: Uuid = Uuid.random(),
    @Reverse("Notes") val staff: StaffMember.ID,
    val text: String = "",
    val createdAt: Instant = Clock.System.now(),
) : HasId<Uuid>
