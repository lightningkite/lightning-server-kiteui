@file:OptIn(com.lightningkite.kiteui.ExperimentalKiteUi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.lightningserver.db.ClientModelRestEndpointsMock
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.lightningserver.db.runTest2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.uuid.Uuid

class ExportLookupFailureTest {
    @Test
    fun aFailedLookupWarnsOnceForTheColumnAndExportsTheIds() = runTest2 {
        val users = ClientModelRestEndpointsMock<FkTestUser, Uuid>(CoroutineScope(Job()), delayAmount = Duration.ZERO)
            .apply { connectivityFailure = true }
        val module = FormModule().apply {
            defaults()
            types = listOf(
                TypeInfo(
                    FkTestUser.serializer(),
                    cache = { ModelCache(users, FkTestUser.serializer(), scope = CoroutineScope(Job())) },
                    page = { null },
                    renderToString = { error("an export must not look titles up one at a time") },
                ),
            )
        }
        val racers = List(100) { ExportTestRacer(club = Uuid.random()) }

        val printed = ByteArrayOutputStream()
        val console = System.out
        System.setOut(PrintStream(printed, true))
        val csv = try {
            exportCsv(module, racers, listOf(ColumnInfo(ExportTestRacer.club)))
        } finally {
            System.setOut(console)
        }

        assertEquals("Club\n" + racers.joinToString("") { "${it.club}\n" }, csv)
        assertEquals(1, printed.toString().lines().count { it.startsWith("WARN: Could not look up the titles") }, printed.toString())
    }
}
