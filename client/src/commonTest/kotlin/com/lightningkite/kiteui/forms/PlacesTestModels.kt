package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.services.data.AdminTitleFields
import com.lightningkite.services.data.Multiline
import com.lightningkite.services.data.Queryable
import kotlinx.serialization.SerialName

// Serial names as short as the spec's examples, so choice keys read as they do there.
@Queryable
@SerialName("Task")
@AdminTitleFields(["summary"])
data class PlacesTask(
    val summary: String = "",
    val due: String = "",
    @Multiline val notes: String = "",
)

@Queryable
@SerialName("Family")
data class PlacesFamily(val children: List<PlacesTask> = listOf(), val chores: List<PlacesTask> = listOf())

class TestView<T>(
    id: String,
    override val alternative: Boolean = false,
    override val developer: Boolean = false,
    private val fitsWhen: (RenderContext<T>) -> Boolean = { true },
) : ViewRenderer<T>, EditRenderer<T> {
    override val id: RendererId = RendererId(id)
    override val name: String = id
    override val intent: String = id
    override fun fits(context: RenderContext<T>, module: FormModule): Boolean = fitsWhen(context)

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<T>, value: Reactive<T>): Unit = error("not drawn here")

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<T>, value: MutableValidated<T>): Unit = error("not drawn here")
}
