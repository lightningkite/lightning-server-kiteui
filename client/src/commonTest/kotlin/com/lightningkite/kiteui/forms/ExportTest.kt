@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.lightningserver.db.ClientModelRestEndpointsMock
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.lightningserver.db.runTest2
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.services.data.ClosedLocalDateRange
import com.lightningkite.services.data.DisplayName
import com.lightningkite.services.data.MultipleReferences
import com.lightningkite.services.data.OngoingLocalDateRange
import com.lightningkite.services.data.Queryable
import com.lightningkite.services.data.References
import com.lightningkite.services.data.Cents
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.Mask
import com.lightningkite.services.database.Modification
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.Query
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.services.files.ServerFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Serializable
enum class ExportTestStatus { Registered, @DisplayName("Did not finish") DidNotFinish }

@Queryable
data class ExportTestRacer(
    override val _id: Uuid = Uuid.random(),
    val name: String = "",
    @References(FkTestUser::class) val club: Uuid? = null,
    @MultipleReferences(FkTestUser::class) val pacers: List<Uuid> = listOf(),
    val status: ExportTestStatus = ExportTestStatus.Registered,
    val paid: Boolean = false,
    val fee: Cents = Cents(0),
    val born: LocalDate? = null,
    val start: LocalDateTime? = null,
    val gate: LocalTime? = null,
    val season: OngoingLocalDateRange? = null,
    val camp: ClosedLocalDateRange? = null,
    val tags: List<String> = listOf(),
    val code: StatusTestCode? = null,
    val address: FieldsTestAddress? = null,
    val photo: ServerFile? = null,
    val notes: String = "",
    val bib: Int = 0,
) : HasId<Uuid>

/** Records every column of text it is asked to export, and exports each value as its own toString. */
class CountingRenderer : ViewRenderer<String> {
    override val id: RendererId = RendererId("counting")
    override val name: String = "Counting"
    override val intent: String = "Counts the columns it exports."
    val calls = mutableListOf<List<Any?>>()

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<String>, value: Reactive<String>) {}

    override suspend fun exportTexts(context: RenderContext<String>, values: List<String>, module: FormModule): List<String> {
        calls += values
        return values
    }
}

class ExportTest {
    private val striders = FkTestUser(name = "Striders")
    private val harriers = FkTestUser(name = "Harriers")
    private val lookups = mutableListOf<Query<FkTestUser>>()
    private val users = object : ClientModelRestEndpointsMock<FkTestUser, Uuid>(CoroutineScope(Job()), delayAmount = Duration.ZERO) {
        override suspend fun query(input: Query<FkTestUser>): List<FkTestUser> {
            lookups += input
            return super.query(input)
        }
    }.apply {
        data[striders._id] = striders
        data[harriers._id] = harriers
    }
    private val userCache = ModelCache(users, FkTestUser.serializer(), scope = CoroutineScope(Job()))
    private var permissions = ModelPermissions.allowAll<ExportTestRacer>()

    private val module = FormModule().apply {
        defaults()
        types = listOf(
            TypeInfo(
                FkTestUser.serializer(),
                cache = { userCache },
                page = { null },
                renderToString = { error("an export must not look titles up one at a time") },
            ),
            TypeInfo(
                ExportTestRacer.serializer(),
                cache = { error("cache not exercised") },
                page = { null },
                renderToString = { "" },
                permissions = { permissions },
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun exportOf(path: AnyOptic<ExportTestRacer>, racer: ExportTestRacer): String {
        val column = ColumnInfo(path)
        return module.exportTexts(column.ctx, listOf((path as Optic<ExportTestRacer, Any?>).get(racer)), column.viewRenderer(module)).single()
    }

    @Test
    fun referenceIsItsTitle() = runTest2 {
        assertEquals("Striders", exportOf(ExportTestRacer.club, ExportTestRacer(club = striders._id)))
        assertEquals("", exportOf(ExportTestRacer.club, ExportTestRacer(club = null)))
    }

    @Test
    fun referenceToAMissingRecordIsAQuestionMark() = runTest2 {
        assertEquals("?", exportOf(ExportTestRacer.club, ExportTestRacer(club = Uuid.random())))
    }

    @Test
    fun referenceThatCantBeLookedUpIsItsId() = runTest2 {
        users.connectivityFailure = true
        val csv = exportCsv(
            module,
            listOf(ExportTestRacer(club = striders._id), ExportTestRacer(club = null), ExportTestRacer(club = harriers._id)),
            listOf(ColumnInfo(ExportTestRacer.club)),
        )
        assertEquals("Club\n${striders._id}\n\n${harriers._id}\n", csv)
        assertEquals(1, lookups.size)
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
        assertEquals(listOf("2026-12-04 17:10"), InstantTextViewRenderer.exportTexts(RenderContext(serializer<Instant>()), listOf(instant), module))
    }

    @Test
    fun dateRangesAreIsoStyle() = runTest2 {
        val racer = ExportTestRacer(
            season = OngoingLocalDateRange(LocalDate(2026, 12, 4)),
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
        .map { ColumnInfo(it) }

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
    fun csvLooksUpAThousandRowsOfReferencesInOneRequestPerColumn() = runTest2 {
        val racers = List(1000) {
            ExportTestRacer(
                club = if (it % 3 == 0) null else if (it % 2 == 0) striders._id else harriers._id,
                pacers = listOf(harriers._id, striders._id).take(it % 3),
            )
        }
        val csv = exportCsv(
            module,
            racers,
            listOf(
                ColumnInfo(ExportTestRacer.club),
                ColumnInfo(ExportTestRacer.club, RendererId("reference-title")),
                ColumnInfo(ExportTestRacer.pacers),
            ),
        )
        assertEquals(3, lookups.size, "one request per reference column")
        val expected = racers.joinToString("") { racer ->
            val club = when (racer.club) { null -> ""; striders._id -> "Striders"; else -> "Harriers" }
            val pacers = racer.pacers.joinToString("; ") { if (it == striders._id) "Striders" else "Harriers" }
            "$club,$club,$pacers\n"
        }
        assertEquals("Club,Club,Pacers\n$expected", csv)
    }

    @Test
    fun csvAsksEachColumnsRendererOnceWithItsValuesInOrder() = runTest2 {
        val counting = CountingRenderer()
        val module = module.copy().apply { register(RendererMatch.type(String.serializer(), priority = 3.0), Place.Line, counting) }
        val racers = List(1000) { ExportTestRacer(name = "R$it", notes = "N$it") }
        val csv = exportCsv(module, racers, listOf(ExportTestRacer.name, ExportTestRacer.notes).map { ColumnInfo(it) })
        assertEquals<List<List<Any?>>>(listOf(racers.map { it.name }, racers.map { it.notes }), counting.calls)
        assertEquals("Name,Notes\n" + racers.joinToString("") { "${it.name},${it.notes}\n" }, csv)
    }

    @Test
    fun csvLeavesAMaskedCellEmpty() = runTest2 {
        permissions = ModelPermissions.allowAll<ExportTestRacer>().copy(
            readMask = Mask(listOf(Condition<ExportTestRacer> { it.name eq "Ann" } to Modification<ExportTestRacer> { it.notes assign "" }))
        )
        val csv = exportCsv(
            module,
            listOf(ExportTestRacer(name = "Ann", notes = "visible"), ExportTestRacer(name = "Cy", notes = "placeholder"), ExportTestRacer(name = "Ann", notes = "also")),
            columns,
        )
        assertEquals("Name,Club,Status,Notes\nAnn,,Registered,visible\nCy,,Registered,\nAnn,,Registered,also\n", csv)
    }

    @Test
    fun aMaskedValueNeverReachesTheRenderer() = runTest2 {
        permissions = ModelPermissions.allowAll<ExportTestRacer>().copy(
            readMask = Mask(listOf(Condition<ExportTestRacer> { it.name eq "Ann" } to Modification<ExportTestRacer> { it.notes assign "" }))
        )
        val counting = CountingRenderer()
        val module = module.copy().apply { register(RendererMatch.type(String.serializer(), priority = 3.0), Place.Line, counting) }
        exportCsv(module, listOf(ExportTestRacer(name = "Ann", notes = "visible"), ExportTestRacer(name = "Cy", notes = "placeholder")), listOf(ColumnInfo(ExportTestRacer.notes)))
        assertEquals(listOf(listOf<Any?>("visible")), counting.calls)
        assertFalse(counting.calls.flatten().any { it == "placeholder" })
    }

    @Test
    fun csvKeepsTextThatLooksLikeAFormulaAsText() = runTest2 {
        val csv = exportCsv(
            module,
            listOf(ExportTestRacer(name = "=1+2", notes = "-1 lap"), ExportTestRacer(name = "@me", notes = "+1")),
            listOf(ExportTestRacer.name, ExportTestRacer.notes).map { ColumnInfo(it) },
        )
        assertEquals("Name,Notes\n'=1+2,'-1 lap\n'@me,'+1\n", csv)
    }

    @Test
    fun csvLeavesANegativeNumberAsANumber() = runTest2 {
        val csv = exportCsv(module, listOf(ExportTestRacer(bib = -5)), listOf(ColumnInfo(ExportTestRacer.bib)))
        assertEquals("Bib\n-5\n", csv)
    }
}
