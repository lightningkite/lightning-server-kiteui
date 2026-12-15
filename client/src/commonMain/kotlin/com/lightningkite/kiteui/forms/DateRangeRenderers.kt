package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.locale.renderToString
import com.lightningkite.kiteui.models.DisabledSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.dynamicThemed
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.l2.field
import com.lightningkite.optics.lensWithBuffer
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.data.ClosedLocalDateRange
import com.lightningkite.services.data.OngoingLocalDateRange
import kotlinx.datetime.LocalDate

// Start and end are edited as typed, in a buffer: a range ending before it starts can't be constructed, so its
// constructor's message is reported as an issue and the dates are kept on screen rather than written.

/** "Dec 4, 2026 – Jan 10, 2027", or "Dec 4, 2026 onward" for an open end, in the date renderer's format. */
private fun formatRange(start: LocalDate, endInclusive: LocalDate?): String =
    if (endInclusive == null) "${start.renderToString()} onward"
    else "${start.renderToString()} – ${endInclusive.renderToString()}"

/** [formatRange] with ISO dates, which read the same in every locale. */
private fun exportRange(start: LocalDate, endInclusive: LocalDate?): String =
    if (endInclusive == null) "$start onward" else "$start – $endInclusive"

/** An [OngoingLocalDateRange] as a start and an end date, with "No end date" for a range still running. */
internal object OngoingDateRangeRenderer : ViewRenderer<OngoingLocalDateRange>, EditRenderer<OngoingLocalDateRange> {
    override val id = RendererId("ongoing-date-range")
    override val name = "Date range"
    override val intent = "Shows a span of days, and picks its start and its end, which may be left open."
    override fun width(context: RenderContext<OngoingLocalDateRange>, module: FormModule): Dimension = 22.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<OngoingLocalDateRange>, value: Reactive<OngoingLocalDateRange>) {
        text { ::content { value().let { formatRange(it.start, it.endInclusive) } } }
    }

    override suspend fun exportTexts(context: RenderContext<OngoingLocalDateRange>, values: List<OngoingLocalDateRange>, module: FormModule): List<String> =
        values.map { exportRange(it.start, it.endInclusive) }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<OngoingLocalDateRange>, value: MutableValidated<OngoingLocalDateRange>) {
        val dates = value.lensWithBuffer<OngoingLocalDateRange, Pair<LocalDate?, LocalDate?>>(
            read = { it.start to it.endInclusive },
            build = { (start, end) ->
                requireNotNull(start) { "Enter a start date" }
                OngoingLocalDateRange(start, end)
            },
        )
        col {
            rowCollapsingToColumn(30.rem) {
                expanding.field("Start") {
                    localDateField { content bind dates.lens(get = { it.first }, modify = { old, start -> start to old.second }) }
                }
                expanding.field("End") {
                    // A disabled date input looks like an enabled one on the web.
                    dynamicThemed { if (dates().second == null) DisabledSemantic else null }.localDateField {
                        ::enabled { dates().second != null }
                        content bind dates.lens(get = { it.second }, modify = { old, end -> old.first to end })
                    }
                }
            }
            row {
                centered.checkbox {
                    // Unticking starts the end on the start day, the shortest range there is.
                    checked bind dates.lens(get = { it.second == null }, modify = { old, open -> old.first to if (open) null else old.first })
                }
                centered.text("No end date")
            }
        }
    }
}

/** A [ClosedLocalDateRange] as a start and an end date. */
internal object ClosedDateRangeRenderer : ViewRenderer<ClosedLocalDateRange>, EditRenderer<ClosedLocalDateRange> {
    override val id = RendererId("date-range")
    override val name = "Date range"
    override val intent = "Shows a span of days, and picks its start and its end."
    override fun width(context: RenderContext<ClosedLocalDateRange>, module: FormModule): Dimension = 22.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<ClosedLocalDateRange>, value: Reactive<ClosedLocalDateRange>) {
        text { ::content { value().let { formatRange(it.start, it.endInclusive) } } }
    }

    override suspend fun exportTexts(context: RenderContext<ClosedLocalDateRange>, values: List<ClosedLocalDateRange>, module: FormModule): List<String> =
        values.map { exportRange(it.start, it.endInclusive) }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<ClosedLocalDateRange>, value: MutableValidated<ClosedLocalDateRange>) {
        val dates = value.lensWithBuffer<ClosedLocalDateRange, Pair<LocalDate?, LocalDate?>>(
            read = { it.start to it.endInclusive },
            build = { (start, end) ->
                requireNotNull(start) { "Enter a start date" }
                requireNotNull(end) { "Enter an end date" }
                ClosedLocalDateRange(start, end)
            },
        )
        rowCollapsingToColumn(30.rem) {
            expanding.field("Start") {
                localDateField { content bind dates.lens(get = { it.first }, modify = { old, start -> start to old.second }) }
            }
            expanding.field("End") {
                localDateField { content bind dates.lens(get = { it.second }, modify = { old, end -> old.first to end }) }
            }
        }
    }
}

internal fun FormModule.registerDateRanges() {
    register(RendererMatch.type(OngoingLocalDateRange.serializer()), Place.Line, OngoingDateRangeRenderer)
    register(RendererMatch.type(OngoingLocalDateRange.serializer()), OngoingDateRangeRenderer)
    register(RendererMatch.type(ClosedLocalDateRange.serializer()), Place.Line, ClosedDateRangeRenderer)
    register(RendererMatch.type(ClosedLocalDateRange.serializer()), ClosedDateRangeRenderer)
}
