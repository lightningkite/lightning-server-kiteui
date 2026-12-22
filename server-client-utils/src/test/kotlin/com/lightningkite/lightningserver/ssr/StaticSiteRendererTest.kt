package com.lightningkite.lightningserver.ssr

import com.lightningkite.kiteui.models.Theme
import com.lightningkite.kiteui.models.flat2
import com.lightningkite.kiteui.models.turns
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.navigation.Routes
import com.lightningkite.kiteui.ssr.SsrRouter
import com.lightningkite.kiteui.views.direct.text
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StaticSiteRendererTest {
    private val folder: File = Files.createTempDirectory("static-site").toFile()

    @AfterTest
    fun deleteFolder() {
        folder.deleteRecursively()
    }

    private fun render(path: String) = runBlocking {
        StaticSiteRenderer(
            router = SsrRouter(
                routes = Routes(parsers = listOf { url -> Page.Direct("Page") { text("At ${url.segments}") } }, renderers = emptyMap()),
                theme = Theme.flat2("test", hue = 0.6.turns),
            ),
            outputDir = folder.resolve("site"),
            baseUrl = "https://example.com",
            routes = listOf(StaticRoute(path)),
        ).renderAll()
    }

    private fun filesWritten() = folder.walk().filter { it.isFile }.map { it.relativeTo(folder).path }.toSet()

    @Test
    fun writesEachRouteToItsOwnFolder() {
        render("/clubs/lehi")
        assertEquals(setOf("site/clubs/lehi/index.html", "site/sitemap.xml"), filesWritten())
    }

    @Test
    fun refusesARouteThatNamesAnotherFolder() {
        render("/")
        val before = filesWritten()
        for (path in listOf("/../other", "/clubs/..", "/clubs/./lehi")) {
            assertFailsWith<IllegalArgumentException>(path) { render(path) }
        }
        assertEquals(before, filesWritten())
    }
}
