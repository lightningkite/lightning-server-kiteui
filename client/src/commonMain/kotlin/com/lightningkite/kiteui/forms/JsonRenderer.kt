package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.components.CodeBlockSemantic
import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.ErrorSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.themed
import com.lightningkite.optics.lensWithBuffer
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.Issue
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.reportReactive
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json

// Not a constant: DefaultJson changes when the app sets its serializers module.  Strict, so a misspelled field is
// reported rather than dropped.
private fun prettyJson() = Json(DefaultJson) {
    prettyPrint = true
    encodeDefaults = true
    ignoreUnknownKeys = false
}

/**
 * Any value as JSON text, shown and typed, for developers: one line in a line, pretty elsewhere.  One renderer, so
 * choosing JSON for a field while editing it reads as JSON too (they share a remembered choice).
 */
internal object JsonTextRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("json")
    override val name = "JSON"
    override val intent = "Shows and types the value as JSON."
    override val developer = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 20.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        if (context.place == Place.Line) text {
            ellipsis = true
            ::content {
                try {
                    DefaultJson.encodeToString(context.serializer, value())
                } catch (e: Exception) {
                    "Error: ${e.message}"
                }
            }
        }
        else themed(CodeBlockSemantic).text {
            wraps = true
            val json = prettyJson()
            ::content {
                try {
                    json.encodeToString(context.serializer, value())
                } catch (e: Exception) {
                    "Error: ${e.message}"
                }
            }
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val json = prettyJson()
        val isWholeValue = context.location == null
        col {
            if (isWholeValue) reportRecordProblems(context.serializer, value)
            themed(CodeBlockSemantic).textArea {
                content bind value.lensWithBuffer(
                    read = { json.encodeToString(context.serializer, it) },
                    build = {
                        try {
                            json.decodeFromString(context.serializer, it)
                        } catch (e: IllegalArgumentException) {
                            // The lines after the first quote the JSON, and each line of an issue reads as a problem.
                            throw IllegalArgumentException(e.message?.lineSequence()?.first(), e)
                        }
                    },
                )
            }
            // A field's own label shows its issues.
            if (isWholeValue) shownWhen { value.issues().isNotEmpty() }.themed(ErrorSemantic).text {
                ::content { value.issues().joinToString("\n") { it.description } }
            }
        }
    }

    /**
     * What the fields of a record would each prevent or report, as JSON has no fields to do so: changing one that is
     * read-only or hidden, and breaking its annotations' or permissions' rules.  Named as they are in the JSON.
     */
    context(module: FormModule)
    private fun ViewWriter.reportRecordProblems(serializer: KSerializer<Any?>, record: MutableValidated<Any?>) {
        if (serializer.descriptor.kind != StructureKind.CLASS) return
        val fields = serializer.fields ?: return
        @Suppress("UNCHECKED_CAST")
        val published = (record as? Draft<Any?>)?.published
        val visibilities = fields.associateWith { module.visibility(record, it) }
        val limits = fields.associateWith { module.limitedToIssueAt(FieldLocation(record, it)) }
        record.reportReactive {
            val edited = record()
            val brokenRules = module.annotationIssues(serializer, edited)
            val problems = if (published == null) brokenRules.map { (path, problem) -> "$path: $problem" } else {
                val saved = published()
                val alreadyBroken = module.annotationIssues(serializer, saved)
                val (editable, locked) = fields.partition { visibilities.getValue(it)() == FieldVisibility.EDIT }
                locked.filter { it.get(saved) != it.get(edited) }.map { "${it.name} can't be changed" } +
                    brokenRules.filter { (path, problem) -> alreadyBroken[path] != problem }.map { (path, problem) -> "$path: $problem" } +
                    editable.mapNotNull { field -> limits.getValue(field)()?.let { "${field.name}: $it" } }
            }
            if (problems.isEmpty()) null else Issue(problems.joinToString("\n"))
        }
    }
}

internal fun FormModule.registerJson() {
    register(RendererMatch(priority = 0.1), Place.Line, JsonTextRenderer)
    register(RendererMatch(priority = 0.1), Place.Block, JsonTextRenderer)
    register(RendererMatch(priority = 0.1), Place.Detail, JsonTextRenderer)
    register(RendererMatch(priority = 0.1), JsonTextRenderer)
}
