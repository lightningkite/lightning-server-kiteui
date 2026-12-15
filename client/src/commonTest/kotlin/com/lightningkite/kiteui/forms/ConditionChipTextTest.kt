package com.lightningkite.kiteui.forms

import com.lightningkite.lightningserver.db.ClientModelRestEndpointsMock
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.lightningserver.db.runTest2
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.remember
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.eq
import com.lightningkite.services.database.inside
import com.lightningkite.services.database.neq
import com.lightningkite.services.database.optics.notNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.serialization.KSerializer
import kotlin.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

@Suppress("UNCHECKED_CAST")
class ConditionChipTextTest {
    private val striders = FkTestUser(name = "Striders")
    private val users = ClientModelRestEndpointsMock<FkTestUser, Uuid>(CoroutineScope(Job()), delayAmount = Duration.ZERO)
        .apply { data[striders._id] = striders }
    private val module = FormModule().apply {
        defaults()
        types = listOf(
            TypeInfo(
                FkTestUser.serializer(),
                cache = { ModelCache(users, FkTestUser.serializer(), scope = CoroutineScope(Job())) },
                page = { null },
                renderToString = { error("not used for chip text") },
            ),
        )
    }

    private fun racers(make: (com.lightningkite.services.database.optics.Lens<ExportTestRacer, ExportTestRacer>) -> Condition<ExportTestRacer>) = Condition(make)

    @Test
    fun aReferenceReadsAsItsRecordsTitle() = runTest2 {
        assertEquals("club is Striders", module.chipText(racers { it.club.notNull eq striders._id }))
        assertEquals("club is Striders or ?", module.chipText(racers { it.club.notNull inside setOf(striders._id, Uuid.NIL) }))
    }

    @Test
    fun aReferenceThatCantBeLookedUpReadsAsItsId() = runTest2 {
        users.connectivityFailure = true
        assertEquals("club is ${striders._id}", module.chipText(racers { it.club.notNull eq striders._id }))
    }

    @Test
    fun nullReadsAsSetOrNotSet() = runTest2 {
        val notSet = racers { it.club eq null }
        val set = racers { it.club neq null }
        assertEquals("club is not set", module.chipText(notSet))
        assertEquals("club is set", module.chipText(set))
        assertEquals("club is not set", notSet.toHumanReadableString())
        assertEquals("club is set", set.toHumanReadableString())
    }

    @Test
    fun otherValuesReadAsTheyExport() = runTest2 {
        assertEquals("status is Did not finish", module.chipText(racers { it.status eq ExportTestStatus.DidNotFinish }))
        assertEquals("name is Ann", module.chipText(racers { it.name eq "Ann" }))
    }

    @Test
    fun theSignedInUserReadsAsMe() = runTest2 {
        val module = module.copy().apply { signedIn = Constant(SignedIn(FkTestUser.serializer().descriptor.serialName, striders._id)) }
        assertEquals("club is me", module.chipText(racers { it.club.notNull eq striders._id }))
        assertEquals("club is ?", module.chipText(racers { it.club.notNull eq Uuid.NIL }))
    }

    @Test
    fun isMeIsOfferedForFieldsReferencingTheSignedInUserAndReadsBackAsARow() = runTest2 {
        fun FormModule.offeredIsMe() = remember { isMeFilters(ExportTestRacer.serializer()) }
        assertEquals(listOf(), module.offeredIsMe().awaitOnce(), "nobody is signed in")
        val module = module.copy().apply { signedIn = Constant(SignedIn(FkTestUser.serializer().descriptor.serialName, striders._id)) }
        val offered = module.offeredIsMe().awaitOnce()
        assertEquals(listOf("Club is me"), offered.map { it.first })
        val row = (offered.single().second as Condition<Any?>).toFilterRow(ExportTestRacer.serializer() as KSerializer<Any?>)
        assertEquals(FilterOperator.Is, row?.operator)
        assertEquals(striders._id, row?.value)
        assertEquals(listOf(), module.copy().apply { signedIn = Constant(SignedIn("some.OtherModel", striders._id)) }.offeredIsMe().awaitOnce())
    }
}
