@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.rowWrapping
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.data.ClosedLocalDateRange
import com.lightningkite.services.data.OngoingLocalDateRange
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialKind
import kotlin.time.Clock
import kotlin.time.Instant

/** A chip per @Status field that has something to say: an enum's value, a date range's Upcoming / Active / Past, or the field's name when a Boolean is true or a nullable is set. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.statusChips(on: Reactive<T>, serializer: KSerializer<T>) {
    val statusFields = serializer.fields.orEmpty().filter { it.isStatus }.mapNotNull { field ->
        field.statusWording()?.let { wording -> Triple(field, wording, form.visibility(on, field)) }
    }
    if (statusFields.isEmpty()) return
    val chips = remember {
        val record = on()
        statusFields.mapNotNull { (field, wording, visibility) ->
            if (visibility() == FieldVisibility.HIDDEN) null else wording(field.get(record))
        }
    }
    rowWrapping {
        ::shown { chips().isNotEmpty() }
        reactive {
            clearChildren()
            for (chip in chips()) centered.card.text(chip)
        }
    }
}

/** "Upcoming" before [start], "Past" after [endInclusive] (never for an open end), otherwise "Active". */
internal fun dateRangeStatus(start: LocalDate, endInclusive: LocalDate?, today: LocalDate): String = when {
    today < start -> "Upcoming"
    endInclusive != null && today > endInclusive -> "Past"
    else -> "Active"
}

internal val Field<*, *>.isStatus: Boolean get() = serializableAnnotations.any { it.fqn == Annotations.Status }

/**
 * What this @Status field says about a value of it: an enum's display name, a date range's [dateRangeStatus], the
 * field's name for a true Boolean or a set nullable ("Terminated" for a set `terminatedAt`), null for nothing to say.
 * Null, with a warning, for a type a status can't be read from.
 */
@Suppress("UNCHECKED_CAST")
internal fun Field<*, *>.statusWording(): ((Any?) -> String?)? {
    val inner = serializer.nullElement() ?: serializer
    fun today() = Clock.System.todayIn(TimeZone.currentSystemDefault())
    return when {
        inner.descriptor.kind == SerialKind.ENUM -> {
            val enum = EnumRenderer.getInstance(serializer as KSerializer<Any?>)
            return { value: Any? -> value?.let { enum.toDisplayName(it) } }
        }
        inner.descriptor.serialName == "kotlin.Boolean" -> { value: Any? -> displayName.takeIf { value == true } }
        inner.descriptor.serialName == OngoingLocalDateRange.serializer().descriptor.serialName ->
            { value: Any? -> (value as OngoingLocalDateRange?)?.let { dateRangeStatus(it.start, it.endInclusive, today()) } }
        inner.descriptor.serialName == ClosedLocalDateRange.serializer().descriptor.serialName ->
            { value: Any? -> (value as ClosedLocalDateRange?)?.let { dateRangeStatus(it.start, it.endInclusive, today()) } }
        serializer.descriptor.isNullable -> {
            val wording = if (inner.descriptor.serialName == Instant.serializer().descriptor.serialName && name.endsWith("At")) displayName.removeSuffix(" At")
            else displayName
            return { value: Any? -> wording.takeIf { value != null } }
        }
        else -> {
            println("WARN: @Status on $name (${serializer.descriptor.serialName}) is skipped: a status chip needs an enum, a Boolean, a date range or a nullable field.")
            null
        }
    }
}
