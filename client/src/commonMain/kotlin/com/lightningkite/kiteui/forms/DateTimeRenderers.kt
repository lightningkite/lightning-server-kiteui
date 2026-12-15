package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.locale.renderToString
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.reactive.Action
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.optics.lensWithBuffer
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.data.nowLocal
import kotlinx.datetime.*
import kotlinx.datetime.format.char
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.time.Clock
import kotlin.time.Instant

// Exports use ISO-style dates, which spreadsheets read as dates; the views' wording ("December 4, 2026") is locale prose.
internal val exportDateTimeFormat = LocalDateTime.Format { date(LocalDate.Formats.ISO); char(' '); hour(); char(':'); minute() }
internal val exportTimeFormat = LocalTime.Format { hour(); char(':'); minute() }

// ===== Views =====

/** A timestamp as a date and time; a table compares rows, which relative wording would make harder. */
internal object InstantTextViewRenderer : ViewRenderer<Instant> {
    override val id = RendererId("instant")
    override val name = "Date and time"
    override val intent = "Shows the date and time in full, for comparing rows."
    override fun width(context: RenderContext<Instant>, module: FormModule): Dimension = 17.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Instant>, value: Reactive<Instant>) {
        text { ::content { value().renderToString() } }
    }

    override suspend fun exportTexts(context: RenderContext<Instant>, values: List<Instant>, module: FormModule): List<String> =
        values.map { exportDateTimeFormat.format(it.toLocalDateTime(TimeZone.currentSystemDefault())) }
}

internal object InstantRelativeViewRenderer : ViewRenderer<Instant> {
    override val id = RendererId("relative-time")
    override val name = "Relative time"
    override val intent = "Shows a recent or coming time as \"2 hours ago\", with the full date and time beside it."
    override fun width(context: RenderContext<Instant>, module: FormModule): Dimension = 17.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Instant>, value: Reactive<Instant>) {
        instantView(value)
    }
}

internal object DateTimeTextViewRenderer : ViewRenderer<LocalDateTime> {
    override val id = RendererId("date-time")
    override val name = "Date and time"
    override val intent = "Shows the date and time."
    override fun width(context: RenderContext<LocalDateTime>, module: FormModule): Dimension = 17.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<LocalDateTime>, value: Reactive<LocalDateTime>) {
        text { ::content { value().renderToString() } }
    }

    override suspend fun exportTexts(context: RenderContext<LocalDateTime>, values: List<LocalDateTime>, module: FormModule): List<String> =
        values.map { exportDateTimeFormat.format(it) }
}

internal object DateTextViewRenderer : ViewRenderer<LocalDate> {
    override val id = RendererId("date")
    override val name = "Date"
    override val intent = "Shows the date."
    override fun width(context: RenderContext<LocalDate>, module: FormModule): Dimension = 11.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<LocalDate>, value: Reactive<LocalDate>) {
        text { ::content { value().renderToString() } }
    }
}

internal object TimeTextViewRenderer : ViewRenderer<LocalTime> {
    override val id = RendererId("time")
    override val name = "Time"
    override val intent = "Shows the time of day."
    override fun width(context: RenderContext<LocalTime>, module: FormModule): Dimension = 6.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<LocalTime>, value: Reactive<LocalTime>) {
        text { ::content { value().renderToString() } }
    }

    override suspend fun exportTexts(context: RenderContext<LocalTime>, values: List<LocalTime>, module: FormModule): List<String> =
        values.map { exportTimeFormat.format(it) }
}

// ===== Editors =====
// Each edits a T or a T? through what the picker holds: [build] turns that into the value, or throws to say it's missing.
// Their widths hold the picker at its widest ("12/31/2026, 12:59 PM") with its icon, and the Now or Today button.

internal class DateTimeInputEditRenderer<T>(private val read: (T) -> LocalDateTime?, private val build: (LocalDateTime?) -> T) : EditRenderer<T> {
    override val id = RendererId("date-time")
    override val name = "Date and time"
    override val intent = "Picks a date and a time, with a button for now."
    override fun width(context: RenderContext<T>, module: FormModule): Dimension = 22.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<T>, value: MutableValidated<T>) {
        val typed = value.lensWithBuffer(read, build)
        fieldTheme.unpadded.row {
            expanding.padded.localDateTimeField { content bind typed }
            padded.button {
                centered.text("Now")
                action = Action("Now") { typed set Clock.System.nowLocal().dateTime }
            }
        }
    }
}

internal class DateInputEditRenderer<T>(private val read: (T) -> LocalDate?, private val build: (LocalDate?) -> T) : EditRenderer<T> {
    override val id = RendererId("date")
    override val name = "Date"
    override val intent = "Picks a date, with a button for today."
    override fun width(context: RenderContext<T>, module: FormModule): Dimension = 16.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<T>, value: MutableValidated<T>) {
        val typed = value.lensWithBuffer(read, build)
        fieldTheme.unpadded.row {
            expanding.padded.localDateField { content bind typed }
            padded.button {
                centered.text("Today")
                action = Action("Today") { typed set Clock.System.nowLocal().date }
            }
        }
    }
}

internal class TimeInputEditRenderer<T>(private val read: (T) -> LocalTime?, private val build: (LocalTime?) -> T) : EditRenderer<T> {
    override val id = RendererId("time")
    override val name = "Time"
    override val intent = "Picks a time of day, with a button for now."
    override fun width(context: RenderContext<T>, module: FormModule): Dimension = 14.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<T>, value: MutableValidated<T>) {
        val typed = value.lensWithBuffer(read, build)
        fieldTheme.unpadded.row {
            expanding.padded.localTimeField { content bind typed }
            padded.button {
                centered.text("Now")
                action = Action("Now") { typed set Clock.System.nowLocal().time }
            }
        }
    }
}

// ===== TimeZone =====

internal object TimeZoneSelectRenderer : ViewRenderer<TimeZone>, EditRenderer<TimeZone> {
    override val id = RendererId("time-zone")
    override val name = "Time zone"
    override val intent = "Shows a time zone's ID and picks one from the list."
    override fun width(context: RenderContext<TimeZone>, module: FormModule): Dimension = 20.rem
    private val allTimeZones by lazy { Constant(TimeZone.availableZoneIds.map { TimeZone.of(it) }) }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<TimeZone>, value: Reactive<TimeZone>) {
        text { ::content { value().id } }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<TimeZone>, value: MutableValidated<TimeZone>) {
        fieldTheme.select { bind(value, allTimeZones) { it.id } }
    }
}

internal object OptionalTimeZoneSelectEditRenderer : EditRenderer<TimeZone?> {
    override val id = RendererId("optional-time-zone")
    override val name = "Time zone"
    override val intent = "Picks a time zone from the list, or none."
    override fun width(context: RenderContext<TimeZone?>, module: FormModule): Dimension = 20.rem
    private val allTimeZones by lazy { Constant(listOf(null) + TimeZone.availableZoneIds.map { TimeZone.of(it) }) }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<TimeZone?>, value: MutableValidated<TimeZone?>) {
        fieldTheme.select { bind(value, allTimeZones) { it?.id ?: "N/A" } }
    }
}

// ===== Registration =====

internal fun FormModule.registerDateTimes() {
    register(RendererMatch.type(Instant.serializer()), Place.Line, InstantTextViewRenderer)
    register(RendererMatch.type(Instant.serializer()), Place.Block, InstantRelativeViewRenderer)
    register(RendererMatch.type(Instant.serializer()), DateTimeInputEditRenderer<Instant>({ it.toLocalDateTime(TimeZone.currentSystemDefault()) }, { it?.toInstant(TimeZone.currentSystemDefault()) ?: throw IllegalArgumentException("Enter a date and time") }))
    register(RendererMatch.type(Instant.serializer().nullable), DateTimeInputEditRenderer<Instant?>({ it?.toLocalDateTime(TimeZone.currentSystemDefault()) }, { it?.toInstant(TimeZone.currentSystemDefault()) }))

    register(RendererMatch.type(LocalDateTime.serializer()), Place.Line, DateTimeTextViewRenderer)
    register(RendererMatch.type(LocalDateTime.serializer()), DateTimeInputEditRenderer<LocalDateTime>({ it }, { it ?: throw IllegalArgumentException("Enter a date and time") }))
    register(RendererMatch.type(LocalDateTime.serializer().nullable), DateTimeInputEditRenderer<LocalDateTime?>({ it }, { it }))

    register(RendererMatch.type(LocalDate.serializer()), Place.Line, DateTextViewRenderer)
    register(RendererMatch.type(LocalDate.serializer()), DateInputEditRenderer<LocalDate>({ it }, { it ?: throw IllegalArgumentException("Enter a date") }))
    register(RendererMatch.type(LocalDate.serializer().nullable), DateInputEditRenderer<LocalDate?>({ it }, { it }))

    register(RendererMatch.type(LocalTime.serializer()), Place.Line, TimeTextViewRenderer)
    register(RendererMatch.type(LocalTime.serializer()), TimeInputEditRenderer<LocalTime>({ it }, { it ?: throw IllegalArgumentException("Enter a time") }))
    register(RendererMatch.type(LocalTime.serializer().nullable), TimeInputEditRenderer<LocalTime?>({ it }, { it }))

    // Deprecated only for storing a TimeZone; matching a field that already is one is what it's still for.
    @Suppress("DEPRECATION") val timeZone = TimeZone.serializer()
    register(RendererMatch.type(timeZone), Place.Line, TimeZoneSelectRenderer)
    register(RendererMatch.type(timeZone), TimeZoneSelectRenderer)
    register(RendererMatch.type(timeZone.nullable), OptionalTimeZoneSelectEditRenderer)
}
