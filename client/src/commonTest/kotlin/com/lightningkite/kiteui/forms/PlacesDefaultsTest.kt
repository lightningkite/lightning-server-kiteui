package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.SerializationRegistry
import com.lightningkite.services.database.VirtualTypeReference
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.modules.EmptySerializersModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlacesDefaultsTest {
    private val module = FormModule().apply { defaults() }

    @Test
    fun textIsAsWideAsItsMaxLengthSuggests() {
        assertEquals(12.0, module.columnWidth(RenderContext(String.serializer())))
        assertEquals(8.0, module.columnWidth(RenderContext(String.serializer(), FieldsTestRacer.name.serializableAnnotations)))
    }

    // The admin resolves each type a server's schema names through a registry, which hands back the real serializer
    // even for an old alias, so the form only ever sees the current serial name.
    @Test
    fun theTypesAServerSchemaNamesAreEditedByTheirRenderers() {
        val registry = SerializationRegistry(EmptySerializersModule()).apply { register(ServerFile.serializer()) }
        val expected = mapOf(
            "kotlin.uuid.Uuid" to "uuid",
            "kotlin.time.Instant" to "date-time",
            "kotlinx.datetime.LocalDate" to "date",
            "com.lightningkite.services.data.Length" to "units",
            "com.lightningkite.Length" to "units",
            "com.lightningkite.services.data.EmailAddress" to "email",
            "com.lightningkite.EmailAddress" to "email",
            "com.lightningkite.services.files.ServerFile" to "upload",
        )
        val chosen = expected.mapValues { (name, _) ->
            val serializer = VirtualTypeReference(name, listOf(), false).serializer(registry, mapOf())
            module.editRenderer(RenderContext(serializer))?.id?.raw
        }
        assertEquals(expected, chosen)
        assertNull(registry["com.lightningkite.Uuid", arrayOf()], "no registry knows the old Uuid name, so no schema can use it")
    }
}
