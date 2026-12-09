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
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.remember

/**
 * A small menu choosing which of [options] draws [context], remembered in [FormModule.remembered].  Each option shows
 * its name and intent; developer ones come last, marked.  It is shown only where a choice is offered: for a collection
 * or a card when there are two or more options, and for a single value only with [FormModule.offerDeveloperRenderers].
 */
context(module: FormModule)
public fun ElementWriter.CanAddTheme.rendererMenu(context: RenderContext<*>, options: List<Renderer<*>>) {
    if (!module.offersChoice(context, options)) return
    val key = module.choiceKey(context)
    rendererMenu(options, chosen = { module.remembered()[key] }) { id ->
        module.remembered set (module.remembered.awaitOnce() + (key to id))
    }
}

internal fun FormModule.offersChoice(context: RenderContext<*>, options: List<Renderer<*>>): Boolean =
    options.size >= 2 && (offerDeveloperRenderers || context.place == Place.Page || context.place == Place.Section || context.place == Place.Card)

/** A menu of [options], marking the one [chosen] names (the first when it names none of them), that calls [choose]. */
internal fun ElementWriter.CanAddTheme.rendererMenu(
    options: List<Renderer<*>>,
    chosen: ReactiveContext.() -> RendererId?,
    choose: suspend (RendererId) -> Unit,
) {
    val current = remember { chosen().let { id -> options.firstOrNull { it.id == id } } ?: options.first() }
    themed(SubtextSemantic).menuButton {
        requireClick = true
        preferredDirection = PopoverPreferredDirection.belowLeft
        row {
            gap = 0.25.rem
            centered.text { ::content { current().name } }
            centered.icon(Icon.chevronDown.resize(1.rem), "Show as")
        }
        opensMenu {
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
    }
}

/**
 * [draw], drawn again when [context]'s remembered choice changes, with [rendererMenu] at its top end when a choice of
 * [options] is offered.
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
