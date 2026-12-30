package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.PopoverPreferredDirection
import com.lightningkite.kiteui.models.SubtextSemantic
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.ViewWriter
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.atTopEnd
import com.lightningkite.kiteui.views.enclosingPopover
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.themed
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember

/**
 * A small three-dot menu choosing which of [options] draws [context], remembered in [FormModule.remembered]; meant for
 * the end of the line that labels what it switches.  Each option shows
 * its name and intent; developer ones come last, marked.  It is shown only where a choice is offered: for a collection,
 * a card or a record's page when there are two or more options, and for a single value only with [FormModule.offerDeveloperRenderers].
 */
context(module: FormModule)
public fun ElementWriter.CanAddTheme.rendererMenu(context: RenderContext<*>, options: List<Renderer<*>>) {
    if (!module.offersChoice(context, options)) return
    // Small and unpadded, so drawn at the end of a label's line it stays on that line.
    themed(SubtextSemantic).unpadded.menuButton {
        requireClick = true
        preferredDirection = PopoverPreferredDirection.belowLeft
        icon(Icon.moreHoriz.resize(1.rem), "Show as")
        opensMenu { rendererChoices(context, options) }
    }
}

/** What [rendererMenu] opens, for a menu that offers other things too; nothing where [rendererMenu] would show nothing. */
context(module: FormModule)
public fun ElementWriter.CanAddTheme.rendererChoices(context: RenderContext<*>, options: List<Renderer<*>>) {
    if (!module.offersChoice(context, options)) return
    val key = module.choiceKey(context)
    val current = remember { options.firstOrNull { it.id == module.remembered()[key] } ?: options.first() }
    rendererChoices(options, current) { id -> module.remembered set (module.remembered.awaitOnce() + (key to id)) }
}

internal fun FormModule.offersChoice(context: RenderContext<*>, options: List<Renderer<*>>): Boolean =
    options.size >= 2 && (offerDeveloperRenderers || context.place in setOf(Place.Page, Place.Section, Place.Card, Place.Detail))

/** Each of [options] by name over its intent, a tick on [current], developer ones marked; choosing one calls [choose]. */
internal fun ElementWriter.CanAddTheme.rendererChoices(
    options: List<Renderer<*>>,
    current: Reactive<Renderer<*>>,
    choose: suspend (RendererId) -> Unit,
) {
    col {
        for (option in options) button {
            row {
                centered.icon(Icon.done.resize(1.rem), "Chosen") { ::opacity { if (current() == option) 1.0 else 0.0 } }
                expanding.col {
                    gap = 0.rem
                    text(if (option.developer) "${option.name} (developer)" else option.name)
                    subtext(option.intent)
                }
            }
            onClick {
                choose(option.id)
                context.enclosingPopover?.close()
            }
        }
    }
}

/**
 * [draw], drawn again when [context]'s remembered choice changes, with [rendererMenu] at its top end, on the line of
 * the label or heading [draw] starts with, when a choice of [options] is offered.
 */
internal fun ViewWriter.withRendererMenu(module: FormModule, context: RenderContext<*>, options: List<Renderer<*>>, draw: ViewWriter.() -> Unit) {
    if (!module.offersChoice(context, options)) return draw()
    val key = module.choiceKey(context)
    val choice = remember { module.remembered()[key] }
    frame {
        swapView { swapping(current = { choice() }) { draw() } }
        with(module) { atTopEnd.rendererMenu(context, options) }
    }
}
