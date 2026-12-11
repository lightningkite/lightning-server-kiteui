package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.navigation.PageNavigator
import com.lightningkite.kiteui.navigation.Routes
import com.lightningkite.kiteui.navigation.pageNavigator
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A list of stored records, drawn as its list, shows each record at [Place.Card]. */
class RecordCardTest {
    private val racers = ListSerializer(FieldsTestRacer.serializer())
    private val page = RenderContext(racers, place = Place.Page, route = "/racers")
    private val rows = Constant(listOf(FieldsTestRacer(name = "Ann", bib = 7, club = "Striders", notes = "secret")))

    private fun module(page: (Any?) -> (() -> Page)?) = FormModule().apply {
        defaults()
        @Suppress("UNCHECKED_CAST")
        types = listOf(
            TypeInfo(
                FieldsTestRacer.serializer(),
                cache = { error("cache not exercised") },
                page = page as (kotlin.uuid.Uuid) -> (() -> Page)?,
                renderToString = { "" },
            )
        )
        remembered = Signal(mapOf(ChoiceKey("Page:com.lightningkite.kiteui.forms.FieldsTestRacer@/racers") to ListCards.id))
    }

    // A link needs a navigator, which an app's root sets up.
    private fun ViewWriter.cards(module: FormModule) {
        context.pageNavigator = PageNavigator { Routes(listOf(), mapOf()) }
        module.view(page, rows)()
    }

    @Test
    fun aCardShowsTheTitleThenTheTablesOtherFieldsAndLinksToTheRecord() {
        val module = module { { Page.Empty } }
        uiTest(content = { cards(module) }) {
            waitForText("Ann")
            val snapshot = snapshot()
            for (shown in listOf("Bib", "7", "Club", "Striders")) assertTrue("\"$shown\"" in snapshot, "$shown:\n$snapshot")
            assertFalse("secret" in snapshot, "a hidden field stays hidden:\n$snapshot")
            assertFalse("\"Name\"" in snapshot, "the title isn't repeated as a line:\n$snapshot")
            assertTrue("Link" in snapshot, snapshot)
        }
    }

    @Test
    fun aRecordWithNoPageIsACardThatLinksNowhere() {
        val module = module { null }
        uiTest(content = { cards(module) }) {
            waitForText("Striders")
        }
    }

    @Test
    fun aModelOverrideAtCardDrawsEachCard() {
        val module = module { null }.apply {
            register(TypeMatch.exactly(FieldsTestRacer.serializer()), Place.Card, object : ViewRenderer<FieldsTestRacer> {
                override val id = RendererId("racer-card")
                override val name = "Racer"
                override val intent = "The app's own card for a racer."
                override fun priority(context: RenderContext<FieldsTestRacer>, module: FormModule): Float = 3f

                context(module: FormModule)
                override fun ElementWriter.CanAddTheme.view(context: RenderContext<FieldsTestRacer>, value: Reactive<FieldsTestRacer>) {
                    text("Racer card")
                }
            })
        }
        uiTest(content = { module.view(page, rows)() }) {
            waitForText("Racer card")
            assertFalse("Striders" in snapshot(), snapshot())
        }
    }
}
