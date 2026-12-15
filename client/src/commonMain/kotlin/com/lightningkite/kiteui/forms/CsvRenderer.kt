@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.components.CodeBlockSemantic
import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.listElement
import com.lightningkite.services.database.default
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind

/**
 * A list of records as CSV text, for copying in and out.  For developers: its parser reads only text, numbers and
 * yes/no, and puts any other column's text into the field as it is, so an ID, a date or an enum would be corrupted.
 */
internal object CsvRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("csv")
    override val name = "CSV"
    override val intent = "Shows and types the records as comma-separated text."
    override val developer = true
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 15.rem

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val elementSerializer = context.serializer.listElement() as KSerializer<Any?>
        val properties = elementSerializer.fields!!.toList()
        val errorMessage = Signal<String?>(null)
        col {
            themed(CodeBlockSemantic).textArea {
                content bind (value as MutableReactive<List<Any?>>).lens(
                    get = { list -> toCsv(list, properties) },
                    modify = { original, csv ->
                        try {
                            errorMessage.value = null
                            fromCsv(csv, properties, elementSerializer)
                        } catch (e: Exception) {
                            errorMessage.value = "CSV parse error: ${e.message}"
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

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val properties = context.serializer.listElement()!!.fields!!.toList()
        themed(CodeBlockSemantic).text {
            wraps = true
            ::content { toCsv(value() as List<Any?>, properties) }
        }
    }

    // ===== CSV Helpers =====

    @Suppress("UNCHECKED_CAST")
    private fun toCsv(list: List<Any?>, properties: List<Field<*, *>>): String {
        val sb = StringBuilder()

        // Header row
        sb.appendLine(properties.joinToString(",") { escapeCsvField(it.name) })

        // Data rows
        for (item in list) {
            if (item == null) continue
            val row = properties.map { prop ->
                val typedProp = prop as Field<Any, Any?>
                val fieldValue = typedProp.get(item)
                escapeCsvField(fieldValue?.toString() ?: "")
            }
            sb.appendLine(row.joinToString(","))
        }

        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun fromCsv(csv: String, properties: List<Field<*, *>>, elementSerializer: KSerializer<Any?>): List<Any?> {
        val lines = csv.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()

        // Parse header to get column order
        val header = parseCsvLine(lines[0])
        val columnMap = header.mapIndexed { index, name -> name to index }.toMap()

        // Parse data rows
        return lines.drop(1).map { line ->
            val fields = parseCsvLine(line)

            // Start with default instance
            var instance = createDefaultInstance(elementSerializer)

            // Set each property from CSV
            for (prop in properties) {
                val colIndex = columnMap[prop.name] ?: continue
                if (colIndex >= fields.size) continue

                val fieldValue = fields[colIndex]
                val typedProp = prop as Field<Any, Any?>

                // Parse the field value based on the property type
                val parsedValue = parseFieldValue(fieldValue, prop)
                if (parsedValue != null || prop.serializer.descriptor.isNullable) {
                    instance = typedProp.set(instance, parsedValue)
                }
            }

            instance
        }
    }

    private fun escapeCsvField(value: String): String {
        return if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    private fun parseCsvLine(line: String): List<String> {
        val fields = mutableListOf<String>()
        var current = StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && !inQuotes -> inQuotes = true
                c == '"' && inQuotes -> {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                }
                c == ',' && !inQuotes -> {
                    fields.add(current.toString())
                    current = StringBuilder()
                }
                else -> current.append(c)
            }
            i++
        }
        fields.add(current.toString())

        return fields
    }

    @Suppress("UNCHECKED_CAST")
    private fun createDefaultInstance(serializer: KSerializer<Any?>): Any {
        // Use the default() extension to create a default instance - by Claude
        return serializer.default() as Any
    }

    private fun parseFieldValue(value: String, prop: Field<*, *>): Any? {
        if (value.isBlank() && prop.serializer.descriptor.isNullable) return null

        val typeName = prop.serializer.descriptor.serialName
        return when {
            typeName == "kotlin.String" -> value
            typeName == "kotlin.Int" -> value.toIntOrNull()
            typeName == "kotlin.Long" -> value.toLongOrNull()
            typeName == "kotlin.Double" -> value.toDoubleOrNull()
            typeName == "kotlin.Float" -> value.toFloatOrNull()
            typeName == "kotlin.Boolean" -> value.lowercase() in listOf("true", "1", "yes")
            typeName == "kotlin.Short" -> value.toShortOrNull()
            typeName == "kotlin.Byte" -> value.toByteOrNull()
            else -> value  // Fallback to string representation
        }
    }
}

internal fun FormModule.registerCsv() {
    // Records only, which their serializer's fields tell.
    val records = RendererMatch<Any?>(
        requireKinds = setOf(StructureKind.LIST),
        requireNullable = false,
        requireOther = { context, _ ->
            val element = context.serializer.listElement()
            element != null && element.descriptor.kind == StructureKind.CLASS && !element.fields.isNullOrEmpty()
        },
        priority = 0.2,
    )
    register(records, Place.Block, CsvRenderer)
    register(records, Place.Section, CsvRenderer)
    register(records, CsvRenderer)
}
