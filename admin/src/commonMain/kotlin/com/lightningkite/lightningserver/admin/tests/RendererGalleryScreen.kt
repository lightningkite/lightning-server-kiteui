package com.lightningkite.lightningserver.admin.tests

import com.lightningkite.kiteui.QueryParameter
import com.lightningkite.kiteui.Routable
import com.lightningkite.kiteui.fileName
import com.lightningkite.kiteui.forms.FormModule
import com.lightningkite.kiteui.forms.Place
import com.lightningkite.kiteui.forms.RenderContext
import com.lightningkite.kiteui.forms.defaults
import com.lightningkite.kiteui.models.SelectedSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.compact
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.dynamicThemed
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.kiteui.views.forEach
import com.lightningkite.lightningserver.admin.HomePage
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.data.Description
import com.lightningkite.services.data.EmailAddress
import com.lightningkite.services.data.Group
import com.lightningkite.services.data.Multiline
import com.lightningkite.services.database.SerializableAnnotation
import com.lightningkite.services.database.default
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.files.ServerFile
import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Serializable
private data class GalleryNested(
    @Description("Display name") val name: String = "Sample",
    val count: Int = 7,
)

@Serializable
private data class GalleryDemo(
    val active: Boolean = true,
    val title: String = "Hello",
    @Multiline val notes: String = "Line one\nLine two",
    @Group("quantityPrice") val quantity: Int = 42,
    @Group("quantityPrice") val price: Double = 3.14,
    val tags: List<String> = listOf("alpha", "beta"),
    val nested: GalleryNested = GalleryNested(),
)

@Serializable
private enum class GalleryEnum { OPTION_A, OPTION_B, OPTION_C }

private class TestCase(
    val label: String,
    val context: RenderContext<Any?>,
    val value: MutableReactive<Any?>,
)

@Suppress("UNCHECKED_CAST")
private fun case(label: String, serializer: KSerializer<*>, initial: Any? = null, annotationFqns: List<String> = emptyList()): TestCase {
    val s = serializer as KSerializer<Any?>
    return TestCase(
        label = label,
        context = RenderContext(s, annotationFqns.map { SerializableAnnotation(fqn = it, values = emptyMap()) }),
        value = Signal(initial ?: s.default()),
    )
}

private fun cases(): List<TestCase> = listOf(
    case("Boolean", Boolean.serializer()),
    case("Boolean?", Boolean.serializer().nullable),
    case("String", String.serializer(), "Hello"),
    case("String @Multiline", String.serializer(), "First line\nSecond line", listOf("com.lightningkite.services.data.Multiline")),
    case("String?", String.serializer().nullable),
    case("Int", Int.serializer(), 42),
    case("Long", Long.serializer(), 9876543210L),
    case("Double", Double.serializer(), 3.14),
    case("Instant", Instant.serializer(), Instant.fromEpochSeconds(1_800_000_000)),
    case("LocalDate", LocalDate.serializer(), LocalDate(2026, 12, 9)),
    case("Uuid", Uuid.serializer(), Uuid.random()),
    case("EmailAddress", EmailAddress.serializer(), EmailAddress("someone@example.com")),
    case("ServerFile?", ServerFile.serializer().nullable),
    case("GalleryEnum", GalleryEnum.serializer(), GalleryEnum.OPTION_B),
    case("List<String>", ListSerializer(String.serializer()), listOf("apple", "banana", "cherry")),
    case("List<Int>", ListSerializer(Int.serializer()), listOf(1, 2, 3, 5, 8)),
    case("Set<String>", SetSerializer(String.serializer()), setOf("red", "green", "blue")),
    case("Set<GalleryEnum>", SetSerializer(GalleryEnum.serializer()), setOf(GalleryEnum.OPTION_A, GalleryEnum.OPTION_C)),
    case("Map<String, Int>", MapSerializer(String.serializer(), Int.serializer()), mapOf("one" to 1, "two" to 2)),
    case("GalleryNested", GalleryNested.serializer()),
    case("GalleryNested?", GalleryNested.serializer().nullable),
    case("GalleryDemo", GalleryDemo.serializer()),
    case(
        "List<GalleryNested>",
        ListSerializer(GalleryNested.serializer()),
        listOf(GalleryNested("Alpha", 1), GalleryNested("Beta", 2), GalleryNested("Gamma", 3)),
    ),
)

/** Each type with every renderer offered for it, developer ones included: its editors, then its views at each place. */
@Routable("renderer-gallery")
class RendererGalleryScreen : Page {
    @QueryParameter
    val filter = Signal<String>("")

    override fun ElementWriter.CanAddTheme.render() {
        val module = FormModule().apply {
            defaults()
            offerDeveloperRenderers = true
            fileUpload = { ServerFile("https://example.com/uploads/${it.fileName()}") }
        }

        val cases = cases()
        val selected = Signal<TestCase?>(cases.firstOrNull())
        val visibleCases = remember {
            val q = filter().trim().lowercase()
            if (q.isEmpty()) cases else cases.filter { it.label.lowercase().contains(q) }
        }

        row {
            sizeConstraints(width = 22.rem).card.col {
                h2("Types")
                fieldTheme.textInput {
                    hint = "Filter by type…"
                    content bind filter
                }
                subtext { ::content { "${visibleCases().size} of ${cases.size} types" } }
                expanding.scrolling.column {
                    forEach(visibleCases) { case ->
                        dynamicThemed { if (selected() === case) SelectedSemantic else null }.compact.card.button {
                            text(case.label)
                            onClick { selected.value = case }
                        }
                    }
                }
            }

            expanding.scrolling.col {
                reactive {
                    clearChildren()
                    val case = selected() ?: return@reactive
                    h1(case.label)

                    card.col {
                        h2("Edit")
                        for (editor in module.editOptions(case.context)) {
                            h3(editor.name)
                            subtext(editor.intent)
                            with(module) { with(editor) { edit(case.context, case.value.validated()) } }
                        }
                    }
                    // A view renderer for T draws a T?, never given a null.
                    @Suppress("UNCHECKED_CAST")
                    val shown = case.context.copy(serializer = (case.context.serializer.nullElement() ?: case.context.serializer) as KSerializer<Any?>)
                    for (place in Place.entries) {
                        val context = shown.copy(place = place)
                        card.col {
                            h2(place.name)
                            for (viewer in module.options(context)) {
                                h3(viewer.name)
                                subtext(viewer.intent)
                                swapView {
                                    swapping(current = { case.value() == null }) { absent ->
                                        // An explicit receiver, or `view` is FormModule's, which only returns a drawing.
                                        val writer = this
                                        if (absent) subtext("null")
                                        else with(module) { with(viewer) { writer.view(context, case.value) } }
                                    }
                                }
                            }
                        }
                    }
                    card.col {
                        h2("Current Value")
                        text { ::content { case.value().toString() } }
                    }
                    card.col {
                        link {
                            text("← Back to Home")
                            ::to { { HomePage() } }
                        }
                    }
                }
            }
        }
    }
}
