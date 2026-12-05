package com.lightningkite.kiteui.forms

import com.lightningkite.lightningserver.db.runTest2
import com.lightningkite.services.data.ClosedLocalDateRange
import com.lightningkite.services.data.DisplayName
import com.lightningkite.services.data.LocalDateRange
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.data.References
import com.lightningkite.services.data.Cents
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.Mask
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.files.ServerFile
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Serializable
enum class ExportTestStatus { Registered, @DisplayName("Did not finish") DidNotFinish }

@Queryable
data class ExportTestRacer(
    override val _id: Uuid = Uuid.random(),
    val name: String = "",
    @References(FkTestUser::class) val club: Uuid? = null,
    val status: ExportTestStatus = ExportTestStatus.Registered,
    val paid: Boolean = false,
    val fee: Cents = Cents(0),
    val born: LocalDate? = null,
    val start: LocalDateTime? = null,
    val gate: LocalTime? = null,
    val season: LocalDateRange? = null,
    val camp: ClosedLocalDateRange? = null,
    val tags: List<String> = listOf(),
    val code: StatusTestCode? = null,
    val address: FieldsTestAddress? = null,
    val photo: ServerFile? = null,
    val notes: String = "",
    val bib: Int = 0,
) : HasId<Uuid>

class ExportTest {
    private val striders = FkTestUser(name = "Striders")
    private val lookups = mutableListOf<Uuid>()
    private var permissions = ModelPermissions.allowAll<ExportTestRacer>()

    private val module = FormModule().apply {
        defaults()
        typeInfo = { name ->
            when (name) {
                FkTestUser.serializer().descriptor.serialName -> TypeInfo(
                    FkTestUser.serializer(),
                    cache = { error("cache not exercised") },
                    page = { null },
                    renderToString = { id ->
                        lookups += id
                        if (id == striders._id) striders.name else error("no such user")
                    },
                )
                ExportTestRacer.serializer().descriptor.serialName -> TypeInfo(
                    ExportTestRacer.serializer(),
                    cache = { error("cache not exercised") },
                    page = { null },
                    renderToString = { "" },
                    permissions = { permissions },
                )
                else -> null
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun exportOf(path: AnyOptic<ExportTestRacer>, racer: ExportTestRacer): String {
        val column = ColumnInfo(path, module)
        return column.renderer(module).exportText(column.ctx, (path as Optic<ExportTestRacer, Any?>).get(racer), module)
    }

    @Test
    fun referenceIsItsTitle() = runTest2 {
        assertEquals("Striders", exportOf(ExportTestRacer.club, ExportTestRacer(club = striders._id)))
        assertEquals("", exportOf(ExportTestRacer.club, ExportTestRacer(club = null)))
    }

    @Test
    fun referenceThatCantBeLookedUpIsItsId() = runTest2 {
        val unknown = Uuid.random()
        assertEquals(unknown.toString(), exportOf(ExportTestRacer.club, ExportTestRacer(club = unknown)))
    }

    @Test
    fun enumIsItsDisplayName() = runTest2 {
        assertEquals("Registered", exportOf(ExportTestRacer.status, ExportTestRacer(status = ExportTestStatus.Registered)))
        assertEquals("Did not finish", exportOf(ExportTestRacer.status, ExportTestRacer(status = ExportTestStatus.DidNotFinish)))
    }

    @Test
    fun booleanIsYesOrNo() = runTest2 {
        assertEquals("Yes", exportOf(ExportTestRacer.paid, ExportTestRacer(paid = true)))
        assertEquals("No", exportOf(ExportTestRacer.paid, ExportTestRacer(paid = false)))
    }

    @Test
    fun centsIsAPlainDecimal() = runTest2 {
        assertEquals("1234.50", exportOf(ExportTestRacer.fee, ExportTestRacer(fee = Cents(123450))))
        assertEquals("-0.05", exportOf(ExportTestRacer.fee, ExportTestRacer(fee = Cents(-5))))
    }

    @Test
    fun datesAreIsoStyle() = runTest2 {
        val racer = ExportTestRacer(
            born = LocalDate(2026, 12, 4),
            start = LocalDateTime(2026, 12, 4, 17, 10, 33),
            gate = LocalTime(7, 5),
        )
        assertEquals("2026-12-04", exportOf(ExportTestRacer.born, racer))
        assertEquals("2026-12-04 17:10", exportOf(ExportTestRacer.start, racer))
        assertEquals("07:05", exportOf(ExportTestRacer.gate, racer))
    }

    @Test
    fun instantIsInTheLocalTimeZone() = runTest2 {
        val instant = LocalDateTime(2026, 12, 4, 17, 10).toInstant(TimeZone.currentSystemDefault())
        assertEquals("2026-12-04 17:10", InstantRenderer.exportText(RenderContext(serializer<Instant>()), instant, module))
    }

    @Test
    fun dateRangesAreIsoStyle() = runTest2 {
        val racer = ExportTestRacer(
            season = LocalDateRange(LocalDate(2026, 12, 4)),
            camp = ClosedLocalDateRange(LocalDate(2026, 12, 4), LocalDate(2027, 1, 10)),
        )
        assertEquals("2026-12-04 onward", exportOf(ExportTestRacer.season, racer))
        assertEquals("2026-12-04 – 2027-01-10", exportOf(ExportTestRacer.camp, racer))
    }

    @Test
    fun nullIsEmpty() = runTest2 {
        val racer = ExportTestRacer()
        for (path in listOf(ExportTestRacer.born, ExportTestRacer.start, ExportTestRacer.gate, ExportTestRacer.season, ExportTestRacer.camp, ExportTestRacer.code, ExportTestRacer.address, ExportTestRacer.photo)) {
            assertEquals("", exportOf(path, racer), "$path")
        }
    }

    @Test
    fun collectionJoinsItsElements() = runTest2 {
        assertEquals("fast; tall", exportOf(ExportTestRacer.tags, ExportTestRacer(tags = listOf("fast", "tall"))))
        assertEquals("", exportOf(ExportTestRacer.tags, ExportTestRacer()))
    }

    @Test
    fun valueClassIsItsInnerValue() = runTest2 {
        assertEquals("A7", exportOf(ExportTestRacer.code, ExportTestRacer(code = StatusTestCode("A7"))))
    }

    @Test
    fun dataClassIsItsTitleField() = runTest2 {
        assertEquals("Provo", exportOf(ExportTestRacer.address, ExportTestRacer(address = FieldsTestAddress(city = "Provo", street = "Main"))))
    }

    @Test
    fun fileIsItsLocation() = runTest2 {
        assertEquals("https://files.example.com/a.png", exportOf(ExportTestRacer.photo, ExportTestRacer(photo = ServerFile("https://files.example.com/a.png"))))
    }

    private val columns = listOf(ExportTestRacer.name, ExportTestRacer.club, ExportTestRacer.status, ExportTestRacer.notes)
        .map { ColumnInfo(it, module) }

    @Test
    fun csvHasTheTableHeadersAndQuotesWhatNeedsIt() = runTest2 {
        val csv = exportCsv(
            module,
            listOf(ExportTestRacer(name = "Ann, Jr.", club = striders._id, status = ExportTestStatus.DidNotFinish, notes = "said \"hi\"\nthen left")),
            columns,
        )
        assertEquals(
            "Name,Club,Status,Notes\n" +
                "\"Ann, Jr.\",Striders,Did not finish,\"said \"\"hi\"\"\nthen left\"\n",
            csv,
        )
    }

    @Test
    fun csvLooksUpEachReferenceOnce() = runTest2 {
        exportCsv(module, List(5) { ExportTestRacer(name = "R$it", club = striders._id) }, columns)
        assertEquals(listOf(striders._id), lookups)
    }

    @Test
    fun csvLeavesAMaskedCellEmpty() = runTest2 {
        permissions = ModelPermissions.allowAll<ExportTestRacer>().copy(
            readMask = Mask(listOf(Condition<ExportTestRacer> { it.name eq "Ann" } to Modification<ExportTestRacer> { it.notes assign "" }))
        )
        val csv = exportCsv(
            module,
            listOf(ExportTestRacer(name = "Ann", notes = "visible"), ExportTestRacer(name = "Cy", notes = "placeholder")),
            columns,
        )
        assertEquals("Name,Club,Status,Notes\nAnn,,Registered,visible\nCy,,Registered,\n", csv)
    }

    @Test
    fun csvKeepsTextThatLooksLikeAFormulaAsText() = runTest2 {
        val csv = exportCsv(
            module,
            listOf(ExportTestRacer(name = "=1+2", notes = "-1 lap"), ExportTestRacer(name = "@me", notes = "+1")),
            listOf(ExportTestRacer.name, ExportTestRacer.notes).map { ColumnInfo(it, module) },
        )
        assertEquals("Name,Notes\n'=1+2,'-1 lap\n'@me,'+1\n", csv)
    }

    @Test
    fun csvLeavesANegativeNumberAsANumber() = runTest2 {
        val csv = exportCsv(module, listOf(ExportTestRacer(bib = -5)), listOf(ColumnInfo(ExportTestRacer.bib, module)))
        assertEquals("Bib\n-5\n", csv)
    }
}
