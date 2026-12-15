package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.locale.renderToString
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.row
import com.lightningkite.kiteui.views.direct.subtext
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.reactiveProcess
import com.lightningkite.reactive.core.remember
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.math.absoluteValue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The current time, updated once a minute, for anything worded relative to now. */
public val nowByMinute: Reactive<Instant> = reactiveProcess {
    while (true) {
        emit(Clock.System.now())
        delay(1.minutes)
    }
}

/**
 * [instant] worded relative to [now]: "just now", "3 minutes ago", "in 2 hours" (same day), "yesterday at 5:10 PM",
 * "tomorrow at 9:00 AM", "4 days ago".  Null beyond 7 days, where only the date itself is useful.
 */
internal fun relativeTime(instant: Instant, now: Instant, zone: TimeZone): String? {
    val gap = instant - now
    val size = gap.absoluteValue
    if (size > 7.days) return null
    if (size < 1.minutes) return "just now"
    fun counted(count: Long, unit: String): String {
        val amount = if (count == 1L) "1 $unit" else "$count ${unit}s"
        return if (gap.isNegative()) "$amount ago" else "in $amount"
    }
    if (size < 1.hours) return counted(size.inWholeMinutes, "minute")
    val at = instant.toLocalDateTime(zone)
    return when (val days = now.toLocalDateTime(zone).date.daysUntil(at.date)) {
        0 -> counted(size.inWholeHours, "hour")
        -1 -> "yesterday at ${at.time.renderToString()}"
        1 -> "tomorrow at ${at.time.renderToString()}"
        else -> counted(days.absoluteValue.toLong(), "day")
    }
}

/** A timestamp read relative to now when it is within a week, with the full date and time beside it. */
internal fun ElementWriter.CanAddTheme.instantView(value: Reactive<Instant?>) {
    val relative = remember { value()?.let { relativeTime(it, nowByMinute(), TimeZone.currentSystemDefault()) } }
    row {
        centered.text { ::content { relative() ?: value()?.renderToString() ?: "—" } }
        centered.subtext {
            ::shown { relative() != null }
            ::content { value()?.renderToString() ?: "" }
        }
    }
}
