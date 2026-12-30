package com.lightningkite.lskiteuistarter

import com.lightningkite.services.data.*
import com.lightningkite.services.database.HasId
import com.lightningkite.services.files.ServerFile
import kotlinx.datetime.*
import kotlinx.datetime.serializers.TimeZoneSerializer
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

// A home-services business's records, from forms study 6 (tmp/renderer-research-6): each model has a different mix of
// fields for the forms engine to lay out.  Permissions are in demo-server's FieldServiceEndpoints.kt.

/** A household or business the company does work for, typed in by the office from a phone call. */
@Queryable
@AdminTitleFields(["firstName", "lastName"])
data class Customer(
    override val _id: Uuid = Uuid.random(),
    @MaxLength(40) val firstName: String = "",
    @MaxLength(40) val lastName: String = "",
    @Description("For a business customer: the company the bill is made out to.")
    @MaxLength(80) val companyName: String? = null,
    val email: EmailAddress? = null,
    @Group("phones") val phone: PhoneNumber? = null,
    @Group("phones") val mobilePhone: PhoneNumber? = null,
    val preferredContact: ContactMethod = ContactMethod.Phone,
    val billingAddress: Address = Address(),
    @Description("Where the work is, when it isn't the billing address.")
    val serviceAddress: Address? = null,
    @Description("Gate codes, pets, where to park.")
    @Multiline @MaxLength(1000) val accessNotes: String = "",
    val source: LeadSource = LeadSource.Other,
    @References(Customer::class) val referredBy: Uuid? = null,
    val accountManager: StaffMember.ID? = null,
    val taxExempt: Boolean = false,
    @Description("The exemption certificate, required while tax exempt.")
    val taxExemptCertificate: ServerFile? = null,
    @Description("May we send seasonal offers?")
    val marketingOptIn: Boolean = false,
    @MaxSize(10) val tags: Set<String> = emptySet(),
    val createdAt: Instant = Clock.System.now(),
) : HasId<Uuid>

/** A US postal address. */
@Queryable
data class Address(
    @MaxLength(80) val line1: String = "",
    @MaxLength(80) val line2: String = "",
    @MaxLength(40) val city: String = "",
    @MaxLength(2) val state: String = "",
    @MaxLength(10) val postalCode: String = "",
)

@Serializable
enum class ContactMethod { Phone, Text, Email, Mail }

@Serializable
enum class LeadSource {
    Referral, Google, Facebook, Nextdoor, Yelp,
    @DisplayName("Yard sign") YardSign,
    Flyer,
    @DisplayName("Repeat customer") RepeatCustomer,
    @DisplayName("Home show") HomeShow,
    Other,
}

/** A bill to a customer: line items of labor and materials, a discount, tax and totals. */
@Queryable
@AdminTitleFields(["number"])
data class Invoice(
    override val _id: Uuid = Uuid.random(),
    @Description("Assigned from the invoice prefix and counter when the invoice is created.")
    val number: String = "",
    @References(Customer::class) val customer: Uuid,
    @Denormalized val customerName: String = "",
    @References(WorkOrder::class) val workOrder: Uuid? = null,
    @Description("The customer's purchase order number, if they gave one.")
    @MaxLength(30) val poNumber: String? = null,
    @Group("dates") val issuedOn: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault()),
    @Group("dates") val dueOn: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault()).plus(30, DateTimeUnit.DAY),
    val terms: PaymentTerms = PaymentTerms.Net30,
    @Status val status: InvoiceStatus = InvoiceStatus.Draft,
    @MaxSize(100) val lineItems: List<InvoiceLine> = emptyList(),
    @Description("A flat amount off the subtotal.  Only an owner may give one.")
    val discount: Cents = Cents(0),
    @Description("As a fraction: 0.0625 is 6.25%.")
    @FloatRange(0.0, 0.2) val taxRate: Double = 0.0625,
    @Denormalized val subtotal: Cents = Cents(0),
    @Denormalized val tax: Cents = Cents(0),
    @Denormalized val total: Cents = Cents(0),
    @Denormalized val amountPaid: Cents = Cents(0),
    @Description("Printed on the invoice.")
    @Multiline @MaxLength(2000) val customerMessage: String = "",
    @Description("Never shown to the customer.")
    @Multiline @MaxLength(4000) val internalNotes: String = "",
    val sentAt: Instant? = null,
    val paidAt: Instant? = null,
    val createdAt: Instant = Clock.System.now(),
    val updatedAt: Instant = Clock.System.now(),
) : HasId<Uuid>

@Queryable
data class InvoiceLine(
    @MaxLength(200) val description: String = "",
    val kind: LineKind = LineKind.Labor,
    @FloatRange(0.0, 10000.0) val quantity: Double = 1.0,
    val unitPrice: Cents = Cents(0),
    val taxable: Boolean = true,
)

@Serializable
enum class LineKind { Labor, Materials, Equipment, Travel, Fee, Other }

@Serializable
enum class PaymentTerms {
    @DisplayName("Due on receipt") DueOnReceipt,
    @DisplayName("Net 7") Net7,
    @DisplayName("Net 15") Net15,
    @DisplayName("Net 30") Net30,
    @DisplayName("Net 45") Net45,
    @DisplayName("Net 60") Net60,
}

@Serializable
enum class InvoiceStatus {
    Draft, Sent,
    @DisplayName("Partially paid") PartiallyPaid,
    Paid, Overdue, Void,
}

/** A recurring service agreement: "mow the Hendricks lawn every Tuesday or Friday morning, April through October". */
@Queryable
data class ServiceSchedule(
    override val _id: Uuid = Uuid.random(),
    @MaxLength(60) val name: String = "",
    @References(Customer::class) val customer: Uuid,
    @Denormalized val customerName: String = "",
    val service: ServiceType = ServiceType.LawnMowing,
    @Description("The first and last days a visit may fall on.")
    val season: ClosedLocalDateRange,
    val frequency: Frequency = Frequency.Weekly,
    @Description("Days a visit may be booked on.")
    val days: Set<DayOfWeek> = setOf(DayOfWeek.MONDAY),
    @Group("window") val arriveAfter: LocalTime = LocalTime(8, 0),
    @Group("window") val arriveBefore: LocalTime = LocalTime(12, 0),
    @IntegerRange(15, 600) val expectedMinutes: Int = 60,
    val crewLead: StaffMember.ID? = null,
    @MaxSize(6) val crew: List<StaffMember.ID> = emptyList(),
    val pricePerVisit: Cents = Cents(0),
    val billing: ScheduleBilling = ScheduleBilling.PerVisit,
    @Description("Dates with no visit: holidays, the customer away.")
    @MaxSize(30) val skipDates: List<LocalDate> = emptyList(),
    @Description("No visits until this date; empty when not paused.")
    val pausedUntil: LocalDate? = null,
    @Serializable(with = TimeZoneSerializer::class) val timeZone: TimeZone = TimeZone.of("America/New_York"),
    @Description("For the crew: what to do and anything to watch out for.")
    @Multiline @MaxLength(1000) val visitInstructions: String = "",
    @Status val active: Boolean = true,
    val createdAt: Instant = Clock.System.now(),
) : HasId<Uuid>

@Serializable
enum class ServiceType {
    @DisplayName("Lawn mowing") LawnMowing,
    Landscaping,
    @DisplayName("Gutter cleaning") GutterCleaning,
    @DisplayName("Snow removal") SnowRemoval,
    @DisplayName("House cleaning") HouseCleaning,
    @DisplayName("Window cleaning") WindowCleaning,
    @DisplayName("Pool service") PoolService,
    @DisplayName("Pest control") PestControl,
    @DisplayName("HVAC maintenance") HvacMaintenance,
    Handyman,
}

@Serializable
enum class Frequency {
    Weekly,
    @DisplayName("Every two weeks") EveryTwoWeeks,
    @DisplayName("Every four weeks") EveryFourWeeks,
    Monthly,
}

@Serializable
enum class ScheduleBilling {
    @DisplayName("Per visit") PerVisit,
    Monthly,
    @DisplayName("Prepaid season") PrepaidSeason,
}

/** One job for a customer, from the phone call reporting it to the work being done and invoiced. */
@Queryable
@AdminTitleFields(["summary"])
data class WorkOrder(
    override val _id: Uuid = Uuid.random(),
    @Description("The job number the customer is given.")
    val number: Int = 0,
    @References(Customer::class) val customer: Uuid,
    @Denormalized val customerName: String = "",
    @MaxLength(120) val summary: String = "",
    @Description("What the customer described, and what was found.")
    @Multiline @MaxLength(5000) val description: String = "",
    @Status val status: WorkOrderStatus = WorkOrderStatus.New,
    val priority: Priority = Priority.Normal,
    val reportedVia: RequestChannel = RequestChannel.Phone,
    val category: ServiceType = ServiceType.Handyman,
    val assignedTo: StaffMember.ID? = null,
    val scheduledFor: LocalDate? = null,
    @FloatRange(0.0, 200.0) val estimatedHours: Double? = null,
    @Description("The price agreed with the customer.  Only an owner may set it.")
    val quotedPrice: Cents? = null,
    @MaxSize(20) val photos: List<ServerFile> = emptyList(),
    val triaged: Signoff? = null,
    @Description("When the customer agreed to the quote, and who took their word.")
    val approvedByCustomer: Signoff? = null,
    val completed: Signoff? = null,
    val cancelled: Cancellation? = null,
    @Description("Never shown to the customer.")
    @Multiline @MaxLength(4000) val internalNotes: String = "",
    @References(Invoice::class) val invoice: Uuid? = null,
    val createdAt: Instant = Clock.System.now(),
    val updatedAt: Instant = Clock.System.now(),
    @Description("Incremented on every write.")
    val version: Long = 0,
) : HasId<Uuid>

/** Who did something, when, and anything they noted. */
@Queryable
data class Signoff(
    @References(User::class) val by: Uuid,
    val at: Instant = Clock.System.now(),
    @MaxLength(500) val note: String = "",
)

@Queryable
data class Cancellation(
    @References(User::class) val by: Uuid,
    val at: Instant = Clock.System.now(),
    val reason: CancelReason = CancelReason.CustomerCancelled,
    @MaxLength(500) val note: String = "",
)

@Serializable
enum class WorkOrderStatus {
    New, Triaged, Scheduled,
    @DisplayName("In progress") InProgress,
    @DisplayName("Waiting on parts") WaitingOnParts,
    @DisplayName("Waiting on customer") WaitingOnCustomer,
    Completed, Invoiced, Cancelled,
}

@Serializable
enum class Priority { Low, Normal, High, Emergency }

@Serializable
enum class RequestChannel {
    Phone, Email, Text,
    @DisplayName("Web form") WebForm,
    @DisplayName("Walk-in") WalkIn,
    @DisplayName("Technician found it") TechnicianFound,
}

@Serializable
enum class CancelReason {
    @DisplayName("Customer cancelled") CustomerCancelled,
    Duplicate,
    @DisplayName("Out of service area") OutOfServiceArea,
    @DisplayName("No response") NoResponse,
    @DisplayName("Too expensive") TooExpensive,
    Other,
}

/** A post on the company website's "Tips" pages, written by staff and published by an owner. */
@Queryable
data class Article(
    override val _id: Uuid = Uuid.random(),
    @MaxLength(90, 50) val title: String = "",
    @Description("The last part of the article's web address: lower-case words joined by hyphens.")
    @ExpectedPattern("[a-z0-9]+(-[a-z0-9]+)*") @MaxLength(60) val slug: String = "",
    @Description("Shown in search results and when the article is shared.")
    @Multiline @MaxLength(280) val summary: String = "",
    @Description("Markdown.")
    @Multiline @MaxLength(50000) val body: String = "",
    @Status val status: ArticleStatus = ArticleStatus.Draft,
    val section: ArticleSection = ArticleSection.HowTo,
    @MaxSize(10) val tags: Set<String> = emptySet(),
    val coverImage: ServerFile? = null,
    @Description("Describes the cover image for people who can't see it.")
    @MaxLength(150) val coverAlt: String = "",
    @MaxSize(12) val gallery: List<ServerFile> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    @References(User::class) val author: Uuid,
    @Denormalized val authorName: String = "",
    @Description("When it goes live.  Empty publishes it when an owner approves it.")
    val publishAt: Instant? = null,
    val seo: SeoOverrides? = null,
    @Description("Shown at the top of the Tips page.")
    val featured: Boolean = false,
    val allowComments: Boolean = true,
    @MultipleReferences(Article::class) @MaxSize(5) val relatedArticles: List<Uuid> = emptyList(),
    val publishedAt: Instant? = null,
    val createdAt: Instant = Clock.System.now(),
    val updatedAt: Instant = Clock.System.now(),
) : HasId<Uuid>

@Queryable
data class Attachment(
    @MaxLength(80) val name: String = "",
    val file: ServerFile,
)

/** What search engines see, when it should differ from the title and summary. */
@Queryable
data class SeoOverrides(
    @MaxLength(60) val metaTitle: String = "",
    @MaxLength(160) val metaDescription: String = "",
    @Description("Keep this article out of search results.")
    val noIndex: Boolean = false,
)

@Serializable
enum class ArticleStatus {
    Draft,
    @DisplayName("In review") InReview,
    Scheduled, Published, Unpublished, Archived,
}

@Serializable
enum class ArticleSection {
    Announcements,
    @DisplayName("Lawn care") LawnCare,
    Gardening,
    @DisplayName("Home maintenance") HomeMaintenance,
    Seasonal, Safety,
    @DisplayName("How-to") HowTo,
    @DisplayName("Case studies") CaseStudies,
    @DisplayName("Company news") CompanyNews,
    Promotions,
    FAQ,
}

/** A business's own settings, set up once and revisited a few times a year. */
@Queryable
@AdminTitleFields(["businessName"])
data class BusinessSettings(
    override val _id: Uuid = Uuid.random(),
    @Group("names") @MaxLength(80) val businessName: String = "",
    @Description("As registered, for invoices and tax forms.")
    @Group("names") @MaxLength(120) val legalName: String = "",

    @Group("branding") val logo: ServerFile? = null,
    @Group("branding") @Description("A hex colour such as #2E7D32, used on invoices and emails.")
    @ExpectedPattern("#[0-9a-fA-F]{6}") val brandColor: String = "#2E7D32",

    @Group("contact") val phone: PhoneNumber? = null,
    @Group("contact") val email: EmailAddress? = null,
    val address: Address = Address(),
    @Serializable(with = TimeZoneSerializer::class) val timeZone: TimeZone = TimeZone.of("America/New_York"),
    val weekStartsOn: DayOfWeek = DayOfWeek.SUNDAY,
    val dateFormat: DateStyle = DateStyle.MonthDayYear,
    val distanceUnit: DistanceUnit = DistanceUnit.Miles,
    @MaxSize(7) val businessHours: List<OpeningHours> = emptyList(),

    @Group("invoiceNumbering") @MaxLength(6) val invoicePrefix: String = "INV-",
    @Group("invoiceNumbering") @IntegerRange(1, 99999999) val nextInvoiceNumber: Int = 1001,
    val defaultTerms: PaymentTerms = PaymentTerms.Net30,
    @Description("As a fraction: 0.0625 is 6.25%.")
    @FloatRange(0.0, 0.2) val defaultTaxRate: Double = 0.0625,
    @Description("Charged on overdue invoices, as a fraction per month.")
    @FloatRange(0.0, 0.1) val lateFeeRate: Double = 0.0,
    @IntegerRange(0, 60) val lateFeeGraceDays: Int = 10,
    val sendInvoiceReminders: Boolean = true,
    @IntegerRange(0, 30) val reminderDaysBeforeDue: Int = 3,
    val acceptCards: Boolean = true,
    val acceptAch: Boolean = false,
    val acceptChecks: Boolean = true,
    @Description("Adds the card processor's fee to card payments.")
    val passCardFeesToCustomer: Boolean = false,
    @Description("Printed at the bottom of every invoice.")
    @Multiline @MaxLength(1000) val invoiceFooter: String = "",

    val requireSignatureOnCompletion: Boolean = true,
    val requirePhotosOnCompletion: Boolean = false,
    val autoAssignNewWorkOrders: Boolean = false,
    val defaultPriority: Priority = Priority.Normal,

    val notifyOnNewWorkOrder: Set<NotificationChannel> = setOf(NotificationChannel.Email),
    @Description("Who hears about new work orders by email.")
    val newWorkOrderEmail: EmailAddress? = null,
    @Description("Texts the customer when the crew is on the way.")
    val textCustomersOnTheWay: Boolean = true,
    @Description("No texts to customers between these times.")
    @Group("quietHours") val quietHoursStart: LocalTime? = LocalTime(21, 0),
    @Group("quietHours") val quietHoursEnd: LocalTime? = LocalTime(7, 0),

    val updatedAt: Instant = Clock.System.now(),
    @References(User::class) val updatedBy: Uuid? = null,
) : HasId<Uuid>

@Queryable
data class OpeningHours(
    val day: DayOfWeek,
    val opens: LocalTime = LocalTime(8, 0),
    val closes: LocalTime = LocalTime(17, 0),
)

@Serializable
enum class DateStyle {
    @DisplayName("12/31/2026") MonthDayYear,
    @DisplayName("31/12/2026") DayMonthYear,
    @DisplayName("2026-12-31") YearMonthDay,
}

@Serializable
enum class DistanceUnit { Miles, Kilometers }

@Serializable
enum class NotificationChannel { Email, @DisplayName("Text message") Sms, @DisplayName("App notification") Push }
