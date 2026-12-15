package com.lightningkite.kiteui.forms

import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals

class NullableCollectionRendererTest {
    private val module = FormModule().apply { defaults() }

    @Test
    fun aNullableMapIsEditedBehindACheckbox() {
        val context = RenderContext(MapSerializer(String.serializer(), String.serializer()).nullable)
        assertEquals<Any?>(OptionalValueEditRenderer, module.editRenderer(context))
    }

    @Test
    fun aNullableListIsEditedBehindACheckbox() {
        val context = RenderContext(ListSerializer(String.serializer()).nullable)
        assertEquals<Any?>(OptionalValueEditRenderer, module.editRenderer(context))
    }

    @Test
    fun aNullableSetIsEditedBehindACheckbox() {
        val context = RenderContext(SetSerializer(String.serializer()).nullable)
        assertEquals<Any?>(OptionalValueEditRenderer, module.editRenderer(context))
    }

    @Test
    fun nullableServerFileIsUploadedByTheFileRenderer() {
        val context = RenderContext(ServerFile.serializer().nullable)
        assertEquals<Any?>(UploadEditRenderer, module.editRenderer(context))
        assertEquals<Any?>(FileLinkViewRenderer, module.viewRenderer(context))
    }
}
