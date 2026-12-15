package com.lightningkite.kiteui.forms

import kotlinx.serialization.descriptors.StructureKind
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A remembered choice and `within` name a renderer by its id, so an id names one kind of renderer.  One renderer drawn
 * for several types (Hex, a number for Int and Long) keeps its id; a view and an editor may share one, as a field's
 * view and editor share their remembered choice.
 */
class RendererIdsTest {
    private fun sharedIds(registrations: List<FormModule.Registration>): Map<RendererId, List<String?>> =
        registrations.groupBy({ it.renderer.id }, { it.renderer::class.simpleName })
            .mapValues { (_, kinds) -> kinds.distinct() }
            .filterValues { it.size > 1 }

    @Test
    fun eachLibraryIdNamesOneRenderer() {
        val module = FormModule().apply { defaults() }
        assertEquals(emptyMap(), sharedIds(module.viewRegistrations.values.flatten()), "views")
        assertEquals(emptyMap(), sharedIds(module.editRegistrations), "editors")
    }

    @Test
    fun aSecondRendererUnderAnIdIsCaught() {
        val module = FormModule().apply {
            defaults()
            register(RendererMatch(requireKinds = setOf(StructureKind.LIST)), Place.Section, TestView<Any?>(TableViewRenderer.id.raw))
        }
        assertEquals(setOf(TableViewRenderer.id), sharedIds(module.viewRegistrations.values.flatten()).keys)
    }
}
