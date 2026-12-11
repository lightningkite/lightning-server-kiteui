package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.ExperimentalKiteUi
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.l2.table
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.kiteui.views.direct.textInput
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.MutableValidated
import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppRendererTest {
    private object ShoutedText : ViewRenderer<String>, EditRenderer<String> {
        override val id = RendererId("shouted")
        override val name = "Shouted"
        override val intent = "Shows text in capitals, to tell it from the library's."
        override fun priority(context: RenderContext<String>, module: FormModule): Float = 3f

        context(module: FormModule)
        override fun ElementWriter.CanAddTheme.view(context: RenderContext<String>, value: Reactive<String>) {
            text { ::content { value().uppercase() } }
        }

        context(module: FormModule)
        override fun ElementWriter.CanAddTheme.edit(context: RenderContext<String>, value: MutableValidated<String>) {
            col {
                text("Shouted")
                textInput { content bind value }
            }
        }
    }

    private val module = FormModule().apply {
        defaults()
        register(TypeMatch.exactly(String.serializer()), Place.Line, ShoutedText)
        register(TypeMatch.exactly(String.serializer()), ShoutedText)
    }
    private val racer = Signal(FieldsTestRacer(name = "Ann", club = "Striders"))

    @Test
    fun aRecordViewDrawsAnAppsStringRenderer() = uiTest(content = {
        view(module, racer as Reactive<FieldsTestRacer>)
    }) {
        assertTrue(snapshot().contains("ANN"), snapshot())
    }

    @Test
    fun aRecordFormEditsWithAnAppsStringRenderer() = uiTest(content = {
        form(module, racer)
    }) {
        val input = assertNotNull(findWithAction("Ann", "setValue"), snapshot())
        assertTrue(snapshot().contains("Shouted"), snapshot())
        setValue(input.path, "Bea")
        waitFor(description = "the name to be written back") { racer.value.name == "Bea" }
    }

    @Test
    fun anAbsentValueReadsAsADashInALineAndNotSetElsewhere() {
        val absent = Constant<LocalDate?>(null)
        uiTest(content = { FormModule().apply { defaults() }.view(RenderContext(LocalDate.serializer().nullable, place = Place.Line), absent)() }) {
            waitForText("—")
            assertTrue("Not set" !in snapshot(), snapshot())
        }
        uiTest(content = { FormModule().apply { defaults() }.view(RenderContext(LocalDate.serializer().nullable, place = Place.Block), absent)() }) {
            waitForText("Not set")
        }
    }

    @OptIn(ExperimentalKiteUi::class)
    @Test
    fun blankTextReadsAsAbsentInACellAndInAField() {
        val module = FormModule().apply { defaults() }
        val blank = Constant(FieldsTestRacer(name = "  ", club = "Striders"))
        uiTest(content = {
            col {
                debugName = "page"
                table(Constant(listOf(blank.value)),Constant(listOf(FieldsTestRacer.name, FieldsTestRacer.club).map { ColumnInfo(it).tableColumn(module) }))
            }
        }) {
            assertTextVisible("—", "page")
            assertTextVisible("Striders", "page")
        }
        uiTest(content = { with(module) { field(blank, FieldsTestRacer.name) } }) {
            waitForText("Not set")
            assertTrue("\"Name\"" in snapshot(), snapshot())
        }
    }
}
