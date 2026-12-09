package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.locale.renderToString
import com.lightningkite.kiteui.reactive.Action
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Constant
import com.lightningkite.services.data.nowLocal
import com.lightningkite.optics.lensWithBuffer
import com.lightningkite.reactive.lensing.validation.validated
import kotlinx.datetime.*
import kotlinx.datetime.format.char
import kotlin.time.Instant

// Exports use ISO-style dates, which spreadsheets read as dates; the views' wording ("December 4, 2026") is locale prose.
internal val exportDateTimeFormat = LocalDateTime.Format { date(LocalDate.Formats.ISO); char(' '); hour(); char(':'); minute() }
internal val exportTimeFormat = LocalTime.Format { hour(); char(':'); minute() }

// ===== Instant (UTC timestamp) =====

public object InstantRenderer : LegacyRenderer<Instant> {
    override val name: String = "Date & Time"
    override suspend fun exportTexts(context: RenderContext<Instant>, values: List<Instant>, module: FormModule): List<String> =
        values.map { exportDateTimeFormat.format(it.toLocalDateTime(TimeZone.currentSystemDefault())) }
    override fun form(
        context: RenderContext<Instant>,
        value: MutableReactive<Instant>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        val typed = value.validated().lensWithBuffer<Instant, LocalDateTime?>(
            read = { it.toLocalDateTime(TimeZone.currentSystemDefault()) },
            build = { it?.toInstant(TimeZone.currentSystemDefault()) ?: throw IllegalArgumentException("Enter a date and time") },
        )
        fieldTheme.unpadded.row {
            expanding.padded.localDateTimeField { content bind typed }
            padded.button {
                centered.text("Now")
                action = Action("Now") { typed set kotlin.time.Clock.System.nowLocal().dateTime }
            }
        }
    }

    override fun view(
        context: RenderContext<Instant>,
        value: Reactive<Instant>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = { instantView(value) }

    // A table compares rows, which relative wording ("2 hours ago", "yesterday at …") makes harder.
    override fun cellView(
        context: RenderContext<Instant>,
        value: Reactive<Instant>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value().renderToString() } }
    }

    override fun cellForm(
        context: RenderContext<Instant>,
        value: MutableReactive<Instant>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<Instant>, module: FormModule): Double = 17.0
}

public object NullableInstantRenderer : LegacyRenderer<Instant?> {
    override val name: String = "Date & Time"
    override suspend fun exportTexts(context: RenderContext<Instant?>, values: List<Instant?>, module: FormModule): List<String> =
        values.map { value -> value?.let { exportDateTimeFormat.format(it.toLocalDateTime(TimeZone.currentSystemDefault())) } ?: "" }
    override fun form(
        context: RenderContext<Instant?>,
        value: MutableReactive<Instant?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldTheme.unpadded.row {
            expanding.padded.localDateTimeField {
                content bind value.lens(
                    get = { it?.toLocalDateTime(TimeZone.currentSystemDefault()) },
                    set = { it?.toInstant(TimeZone.currentSystemDefault()) }
                )
            }
            padded.button {
                centered.text("Now")
                action = Action("Now") { value set kotlin.time.Clock.System.now() }
            }
        }
    }

    override fun view(
        context: RenderContext<Instant?>,
        value: Reactive<Instant?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = { instantView(value) }

    override fun cellView(
        context: RenderContext<Instant?>,
        value: Reactive<Instant?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value()?.renderToString() ?: "—" } }
    }

    override fun cellForm(
        context: RenderContext<Instant?>,
        value: MutableReactive<Instant?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<Instant?>, module: FormModule): Double = 17.0
}

// ===== LocalDateTime =====

public object LocalDateTimeRenderer : LegacyRenderer<LocalDateTime> {
    override val name: String = "Date & Time"
    override suspend fun exportTexts(context: RenderContext<LocalDateTime>, values: List<LocalDateTime>, module: FormModule): List<String> =
        values.map { exportDateTimeFormat.format(it) }
    override fun form(
        context: RenderContext<LocalDateTime>,
        value: MutableReactive<LocalDateTime>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        val typed = value.validated().lensWithBuffer<LocalDateTime, LocalDateTime?>(
            read = { it },
            build = { it ?: throw IllegalArgumentException("Enter a date and time") },
        )
        fieldTheme.unpadded.row {
            expanding.padded.localDateTimeField { content bind typed }
            padded.button {
                centered.text("Now")
                action = Action("Now") { typed set kotlin.time.Clock.System.nowLocal().dateTime }
            }
        }
    }

    override fun view(
        context: RenderContext<LocalDateTime>,
        value: Reactive<LocalDateTime>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value().renderToString() } }
    }

    override fun cellForm(
        context: RenderContext<LocalDateTime>,
        value: MutableReactive<LocalDateTime>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<LocalDateTime>, module: FormModule): Double = 17.0
}

public object NullableLocalDateTimeRenderer : LegacyRenderer<LocalDateTime?> {
    override val name: String = "Date & Time"
    override suspend fun exportTexts(context: RenderContext<LocalDateTime?>, values: List<LocalDateTime?>, module: FormModule): List<String> =
        values.map { value -> value?.let { exportDateTimeFormat.format(it) } ?: "" }
    override fun form(
        context: RenderContext<LocalDateTime?>,
        value: MutableReactive<LocalDateTime?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldTheme.unpadded.row {
            expanding.padded.localDateTimeField { content bind value }
            padded.button {
                centered.text("Now")
                action = Action("Now") { value set kotlin.time.Clock.System.nowLocal().dateTime }
            }
        }
    }

    override fun view(
        context: RenderContext<LocalDateTime?>,
        value: Reactive<LocalDateTime?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value()?.renderToString() ?: "—" } }
    }

    override fun cellForm(
        context: RenderContext<LocalDateTime?>,
        value: MutableReactive<LocalDateTime?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<LocalDateTime?>, module: FormModule): Double = 17.0
}

// ===== LocalDate =====

public object LocalDateRenderer : LegacyRenderer<LocalDate> {
    override val name: String = "Date"
    override fun form(
        context: RenderContext<LocalDate>,
        value: MutableReactive<LocalDate>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        val typed = value.validated().lensWithBuffer<LocalDate, LocalDate?>(
            read = { it },
            build = { it ?: throw IllegalArgumentException("Enter a date") },
        )
        fieldTheme.unpadded.row {
            expanding.padded.localDateField { content bind typed }
            padded.button {
                centered.text("Today")
                action = Action("Today") { typed set kotlin.time.Clock.System.nowLocal().date }
            }
        }
    }

    override fun view(
        context: RenderContext<LocalDate>,
        value: Reactive<LocalDate>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value().renderToString() } }
    }

    override fun cellForm(
        context: RenderContext<LocalDate>,
        value: MutableReactive<LocalDate>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<LocalDate>, module: FormModule): Double = 11.0
}

public object NullableLocalDateRenderer : LegacyRenderer<LocalDate?> {
    override val name: String = "Date"
    override fun form(
        context: RenderContext<LocalDate?>,
        value: MutableReactive<LocalDate?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldTheme.unpadded.row {
            expanding.padded.localDateField { content bind value }
            padded.button {
                centered.text("Today")
                action = Action("Today") { value set kotlin.time.Clock.System.nowLocal().date }
            }
        }
    }

    override fun view(
        context: RenderContext<LocalDate?>,
        value: Reactive<LocalDate?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value()?.renderToString() ?: "—" } }
    }

    override fun cellForm(
        context: RenderContext<LocalDate?>,
        value: MutableReactive<LocalDate?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<LocalDate?>, module: FormModule): Double = 11.0
}

// ===== LocalTime =====

public object LocalTimeRenderer : LegacyRenderer<LocalTime> {
    override val name: String = "Time"
    override suspend fun exportTexts(context: RenderContext<LocalTime>, values: List<LocalTime>, module: FormModule): List<String> =
        values.map { exportTimeFormat.format(it) }
    override fun form(
        context: RenderContext<LocalTime>,
        value: MutableReactive<LocalTime>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        val typed = value.validated().lensWithBuffer<LocalTime, LocalTime?>(
            read = { it },
            build = { it ?: throw IllegalArgumentException("Enter a time") },
        )
        fieldTheme.unpadded.row {
            expanding.padded.localTimeField { content bind typed }
            padded.button {
                centered.text("Now")
                action = Action("Now") { typed set kotlin.time.Clock.System.nowLocal().time }
            }
        }
    }

    override fun view(
        context: RenderContext<LocalTime>,
        value: Reactive<LocalTime>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value().renderToString() } }
    }

    override fun cellForm(
        context: RenderContext<LocalTime>,
        value: MutableReactive<LocalTime>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<LocalTime>, module: FormModule): Double = 6.0
}

public object NullableLocalTimeRenderer : LegacyRenderer<LocalTime?> {
    override val name: String = "Time"
    override suspend fun exportTexts(context: RenderContext<LocalTime?>, values: List<LocalTime?>, module: FormModule): List<String> =
        values.map { value -> value?.let { exportTimeFormat.format(it) } ?: "" }
    override fun form(
        context: RenderContext<LocalTime?>,
        value: MutableReactive<LocalTime?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldTheme.unpadded.row {
            expanding.padded.localTimeField { content bind value }
            padded.button {
                centered.text("Now")
                action = Action("Now") { value set kotlin.time.Clock.System.nowLocal().time }
            }
        }
    }

    override fun view(
        context: RenderContext<LocalTime?>,
        value: Reactive<LocalTime?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value()?.renderToString() ?: "—" } }
    }

    override fun cellForm(
        context: RenderContext<LocalTime?>,
        value: MutableReactive<LocalTime?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<LocalTime?>, module: FormModule): Double = 6.0
}

// ===== TimeZone =====

public object TimeZoneRenderer : LegacyRenderer<TimeZone> {
    override val name: String = "Time Zone"
    private val allTimeZones by lazy { Constant(TimeZone.availableZoneIds.map { TimeZone.of(it) }) }

    override fun form(
        context: RenderContext<TimeZone>,
        value: MutableReactive<TimeZone>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldTheme.select {
            bind(value, allTimeZones) { it.id }
        }
    }

    override fun view(
        context: RenderContext<TimeZone>,
        value: Reactive<TimeZone>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value().id } }
    }

    override fun cellForm(
        context: RenderContext<TimeZone>,
        value: MutableReactive<TimeZone>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<TimeZone>, module: FormModule): Double = 20.0
}

public object NullableTimeZoneRenderer : LegacyRenderer<TimeZone?> {
    override val name: String = "Time Zone"
    private val allTimeZones by lazy { Constant(listOf(null) + TimeZone.availableZoneIds.map { TimeZone.of(it) }) }

    override fun form(
        context: RenderContext<TimeZone?>,
        value: MutableReactive<TimeZone?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        fieldTheme.select {
            bind(value, allTimeZones) { it?.id ?: "N/A" }
        }
    }

    override fun view(
        context: RenderContext<TimeZone?>,
        value: Reactive<TimeZone?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = {
        text { ::content { value()?.id ?: "—" } }
    }

    override fun cellForm(
        context: RenderContext<TimeZone?>,
        value: MutableReactive<TimeZone?>,
        module: FormModule
    ): ElementWriter.CanAddTheme.() -> Unit = form(context, value, module)

    override fun columnWidth(context: RenderContext<TimeZone?>, module: FormModule): Double = 20.0
}

// ===== Registration =====

public fun FormModule.registerDateTimes() {
    register(Selector(type = "kotlin.time.Instant"), InstantRenderer)
    register(Selector(type = "kotlin.time.Instant?"), NullableInstantRenderer)
    register(Selector(type = "kotlinx.datetime.LocalDateTime"), LocalDateTimeRenderer)
    register(Selector(type = "kotlinx.datetime.LocalDateTime?"), NullableLocalDateTimeRenderer)
    register(Selector(type = "kotlinx.datetime.LocalDate"), LocalDateRenderer)
    register(Selector(type = "kotlinx.datetime.LocalDate?"), NullableLocalDateRenderer)
    register(Selector(type = "kotlinx.datetime.LocalTime"), LocalTimeRenderer)
    register(Selector(type = "kotlinx.datetime.LocalTime?"), NullableLocalTimeRenderer)
    register(Selector(type = "kotlinx.datetime.TimeZone"), TimeZoneRenderer)
    register(Selector(type = "kotlinx.datetime.TimeZone?"), NullableTimeZoneRenderer)
}
