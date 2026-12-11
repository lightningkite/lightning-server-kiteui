@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.optics.*
import com.lightningkite.services.data.CaselessString
import com.lightningkite.services.data.TrimmedCaselessString
import com.lightningkite.services.data.TrimmedString
import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.select
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.context.invoke
import com.lightningkite.services.database.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.ContextualSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.NothingSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** A sort part as one choice of field and direction, offered from the sortable fields of the type it sorts. */
internal object SortChoice : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("sort")
    override val name = "Sort"
    override val intent = "Picks a field to sort by and the direction."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 20.rem
    // Told apart by the serializer's class, which a match can't see.
    override fun priority(context: RenderContext<Any?>, module: FormModule): Float? = if (context.serializer is SortPartSerializer<*>) 1f else null

    private val stringTypes = setOf(
        Char.serializer().descriptor.serialName,
        String.serializer().descriptor.serialName,
        CaselessString.serializer().descriptor.serialName,
        TrimmedString.serializer().descriptor.serialName,
        TrimmedCaselessString.serializer().descriptor.serialName,
    )

    private val comparableTypes = setOf(
        Boolean.serializer().descriptor.serialName,
        Byte.serializer().descriptor.serialName,
        Short.serializer().descriptor.serialName,
        Int.serializer().descriptor.serialName,
        Long.serializer().descriptor.serialName,
        UByte.serializer().descriptor.serialName,
        UShort.serializer().descriptor.serialName,
        UInt.serializer().descriptor.serialName,
        ULong.serializer().descriptor.serialName,
        Uuid.serializer().descriptor.serialName,
        Instant.serializer().descriptor.serialName,
        LocalDate.serializer().descriptor.serialName,
        LocalDateTime.serializer().descriptor.serialName,
        LocalTime.serializer().descriptor.serialName,
        Duration.serializer().descriptor.serialName,
        DurationMsSerializer.descriptor.serialName,
    ) + stringTypes

    private class SortOptions(module: FormModule, serializer: SortPartSerializer<Any?>) {
        val options = ArrayList<SortPart<Any?>>()

        init {
            fun traverse(serializer: KSerializer<Any?>, base: Optic<Any?, Any?>) {
                serializer.fields?.forEach { prop ->
                    val ser = prop.serializer.let {
                        @Suppress("UNCHECKED_CAST")
                        if (it is ContextualSerializer<*>) module.serializersModule.getContextual(it as ContextualSerializer<Any>)
                        else it
                    }
                    if (ser.descriptor.serialName in comparableTypes) {
                        val access = base + prop
                        if (ser.descriptor.serialName !in stringTypes) {
                            options += listOf(
                                SortPart(access, ascending = true, ignoreCase = false),
                                SortPart(access, ascending = false, ignoreCase = false),
                            )
                        } else {
                            options += listOf(
                                SortPart(access, ascending = true, ignoreCase = false),
                                SortPart(access, ascending = false, ignoreCase = false),
                                SortPart(access, ascending = true, ignoreCase = true),
                                SortPart(access, ascending = false, ignoreCase = true),
                            )
                        }
                    }
                }
            }
            traverse(serializer.inner, IdentityLens(serializer.inner))
            options.sortByDescending {
                it.field.fields.lastOrNull()?.indexed ?: false
            }
        }

        fun toString(it: SortPart<Any?>): String {
            val path = it.field.fields.joinToString(" / ") { it.displayName }
            return if (it.field.coerceToOptic().serializer.descriptor.serialName in stringTypes) {
                when {
                    it.ignoreCase && it.ascending -> "$path A-Z"
                    it.ignoreCase -> "$path Z-A"
                    it.ascending -> "$path A-z (case sensitive)"
                    else -> "$path z-A (case sensitive)"
                }
            } else {
                if (it.ascending) "$path Low - High"
                else "$path High - Low"
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        val sortOptions = SortOptions(module, context.serializer as SortPartSerializer<Any?>)
        text { ::content { sortOptions.toString(value() as SortPart<Any?>) } }
    }

    @Suppress("UNCHECKED_CAST")
    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        val sortOptions = SortOptions(module, context.serializer as SortPartSerializer<Any?>)
        fieldTheme.select {
            bind(value as MutableReactive<SortPart<Any?>>, Constant(sortOptions.options), sortOptions::toString)
        }
    }
}

internal fun FormModule.registerSortPath() {
    @Suppress("UNCHECKED_CAST")
    val sortPart = TypeMatch.exactly(SortPartSerializer(NothingSerializer())) as TypeMatch<Any?>
    register(sortPart, Place.Line, SortChoice)
    register(sortPart, SortChoice)
}
