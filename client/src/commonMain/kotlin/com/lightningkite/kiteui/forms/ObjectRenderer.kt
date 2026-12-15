@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.frame
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.StructureKind

/** A Kotlin `object`, which has nothing to edit, shown by its type's name. */
internal object SingletonRenderer : ViewRenderer<Any?>, EditRenderer<Any?> {
    override val id = RendererId("object")
    override val name = "Name"
    override val intent = "Names a value that has only one possible state."
    override fun width(context: RenderContext<Any?>, module: FormModule): Dimension = 10.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<Any?>, value: Reactive<Any?>) {
        text(context.displayName)
    }

    override suspend fun exportTexts(context: RenderContext<Any?>, values: List<Any?>, module: FormModule): List<String> =
        values.map { context.displayName }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<Any?>, value: MutableValidated<Any?>) {
        frame { }
    }
}

internal fun FormModule.registerSingletonObject() {
    val singleton = RendererMatch<Any?>(requireKinds = setOf(StructureKind.OBJECT), requireNullable = false)
    register(singleton, Place.Line, SingletonRenderer)
    register(singleton, SingletonRenderer)
}
