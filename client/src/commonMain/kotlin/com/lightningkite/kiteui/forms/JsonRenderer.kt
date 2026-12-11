package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.components.CodeBlockSemantic
import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import kotlinx.serialization.json.Json

private val prettyJson = Json {
    prettyPrint = true
    encodeDefaults = true
}

/**
 * Any value as JSON text, shown and typed, for developers: one line in a line, pretty elsewhere.  One renderer, so
 * choosing JSON for a field while editing it reads as JSON too (they share a remembered choice).
 */
internal object JsonText : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("json")
    override val name = "JSON"
    override val intent = "Shows and types the value as JSON."
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float = 0.1f
    override val developer = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 20.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        if (context.place == Place.Line) text {
            ellipsis = true
            ::content {
                try {
                    Json.encodeToString(context.serializer, value())
                } catch (e: Exception) {
                    "Error: ${e.message}"
                }
            }
        }
        else themed(CodeBlockSemantic).text {
            wraps = true
            ::content {
                try {
                    prettyJson.encodeToString(context.serializer, value())
                } catch (e: Exception) {
                    "Error: ${e.message}"
                }
            }
        }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val errorMessage = Signal<String?>(null)
        col {
            themed(CodeBlockSemantic).textArea {
                content bind value.lens(
                    get = {
                        try {
                            prettyJson.encodeToString(context.serializer, it)
                        } catch (e: Exception) {
                            "Error encoding: ${e.message}"
                        }
                    },
                    modify = { original, newJson ->
                        try {
                            errorMessage.value = null
                            prettyJson.decodeFromString(context.serializer, newJson)
                        } catch (e: Exception) {
                            errorMessage.value = "Parse error: ${e.message}"
                            original
                        }
                    }
                )
            }
            text {
                ::shown { errorMessage() != null }
                ::content { errorMessage() ?: "" }
            }
        }
    }
}

internal fun FormModule.registerJson() {
    register(TypeMatch.anything, Place.Line, JsonText)
    register(TypeMatch.anything, Place.Block, JsonText)
    register(TypeMatch.anything, JsonText)
}
