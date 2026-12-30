package com.lightningkite.lightningserver.typed.sdk

import com.lightningkite.lightningserver.auth.noAuth
import com.lightningkite.lightningserver.definition.builder.ServerBuilder
import com.lightningkite.lightningserver.typed.ModelRestEndpoints
import com.lightningkite.lightningserver.typed.modelInfo
import com.lightningkite.lightningserver.typed.sdk.SDK.writeUsingDefaultSettings
import com.lightningkite.services.database.Database
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.kfile.KFile
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.uuid.Uuid

@Serializable
data class Widget(override val _id: Uuid = Uuid.random()) : HasId<Uuid>

object WidgetServer : ServerBuilder() {
    val database = setting("database", Database.Settings())
    val widgets = path.path("widgets") module WidgetEndpoints
}

object WidgetEndpoints : ServerBuilder() {
    val info = WidgetServer.database.modelInfo(
        auth = noAuth,
        tableName = "Widget",
        permissions = { ModelPermissions.allowAll<Widget>() },
    )
    val rest = path.path("rest") include ModelRestEndpoints(info)
}

class CachingSdkTest {
    @Test
    fun constructorCreatesNoCaches() {
        val output = KFile("./build/test-caching-sdk")
        CachingSdk("com.example").writeUsingDefaultSettings(WidgetServer, output)

        val type = "ModelCache<com.lightningkite.lightningserver.typed.sdk.Widget, kotlin.uuid.Uuid>"
        assertContains(
            output.then("CachedApi.kt").readString(),
            """
            |	private var _widgets: $type? = null
            |	open val widgets: $type
            |		get() = _widgets ?: ModelCache(
            """.trimMargin()
        )
    }
}
