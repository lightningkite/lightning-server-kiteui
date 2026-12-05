//
// CODE REVIEW SUMMARY
// ===================
// This file manages admin panel authentication, settings, and server connection state.
// It provides reactive properties that automatically update the UI when credentials change.
//
// IMPROVEMENT SUGGESTIONS:
//
// 1. POTENTIAL NULL POINTER (Line 48): The `!!` operator on subjects[c.userType] will crash
//    if the userType doesn't exist in the subjects map. Consider using `subjects[c.userType]
//    ?: return@remember null` with a warning log.
//
// 2. HARDCODED URL (Line 54): The "/meta/kschema" path is hardcoded. Consider making this
//    configurable or defining it as a constant for easier maintenance.
//
// 3. ERROR HANDLING (Lines 83-93): The loadedPermissions catch blocks handle 401/403 silently
//    returning empty permissions. Consider logging these for debugging purposes.
//
// 4. UNUSED FUNCTIONS (Lines 103-110): The `printDescriptorBetter` and `printDescriptorNested`
//    functions appear to be debug utilities. If not used in production, consider removing
//    or moving to a debug-only file.
//
// 5. MAGIC NUMBER (Line 77): The 30.minutes duration for unlockDestructiveActions is hardcoded.
//    Consider extracting to a named constant like `DESTRUCTIVE_ACTION_TIMEOUT`.
//
// 6. EXCEPTION SWALLOWING (Lines 125-127): The catch block in adminServer rethrows the same
//    exception without adding context. Either add context or remove the try-catch.
//
// 7. MISSING DOCUMENTATION: Public properties like `serverUrl`, `adminCredentials`,
//    `adminAuthentication`, `serverSchema`, `adminSettings`, etc. lack KDoc comments
//    explaining their purpose and usage.
//
package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.fetch
import com.lightningkite.kiteui.forms.FieldOrder
import com.lightningkite.kiteui.forms.FieldVisibility
import com.lightningkite.kiteui.forms.FormModule
import com.lightningkite.kiteui.forms.SignedIn
import com.lightningkite.kiteui.forms.nowByMinute
import com.lightningkite.lightningserver.sessions.proofs.LiveAuthClientEndpoints
import kotlin.coroutines.cancellation.CancellationException
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.navigation.DefaultUriFormat
import com.lightningkite.kiteui.navigation.UrlProperties
import com.lightningkite.kiteui.navigation.encodeToString
import com.lightningkite.kiteui.reactive.PersistentProperty
import com.lightningkite.lightningserver.LsErrorException
import com.lightningkite.lightningserver.auth.LightningServerAuthentication
import com.lightningkite.lightningserver.typed.LightningServerKSchema
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.core.rememberSuspending
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.database.WrappingSerializer
import com.lightningkite.services.database.childSerializersOrNull
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.typeParametersSerializersOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementDescriptors
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant


@Serializable
data class AdminCredentials(
    val session: String? = null,
    val userType: String? = null,
)

val serverUrl = PersistentProperty("url", "http://localhost:8080")
val adminCredentials = PersistentProperty<AdminCredentials?>("credentials", null)
val adminAuthentication = remember {
    val c = adminCredentials() ?: return@remember null
    if(c.session == null) return@remember null
    LightningServerAuthentication(
        subject = adminServer().authEndpoints(null).subjects[c.userType ?: return@remember null]!!,
        subjectPath = c.userType,
        c.session
    )
}
val serverSchema = rememberSuspending {
    fetch(serverUrl() + "/meta/kschema")
        .text()
        .let { DefaultJson.decodeFromString(LightningServerKSchema.serializer(), it) }
}

@Serializable
data class AdminSettings(
    val showHiddenFields: Boolean = false,
    val editAllFields: Boolean = false,
    val showAlternativeEditOptions: Boolean = false,
    val fieldsInDeclaredOrder: Boolean = false,
    /** A record's related records are listed on its page when there are at most this many; 0 shows only links. */
    val inlineRelatedUpTo: Int = 10,
    val showEndpoints: Boolean = false,
    val unlockDestructiveActions: Instant? = null,
    val liveData: Boolean = true,
    /** On a wide window, a list opens the selected record beside it instead of in its place. */
    val sideBySide: Boolean = true,
)

val adminSettings = PersistentProperty("adminSettings", AdminSettings())
val unlockDestructiveActions = remember {
    nowByMinute() < (adminSettings().unlockDestructiveActions ?: Instant.DISTANT_PAST) + 30.minutes
}
val loadedPermissions: Reactive<Map<String, ModelPermissions<out HasId<out Comparable<*>>>>> = rememberSuspending {
    val auth = adminAuthentication()
    adminServer().models.entries.map {
        async {
            it.key to try {
                it.value.cache(auth).uncached.permissions()
            } catch (e: LsErrorException) {
                if (e.status == 403) ModelPermissions()
                else if (e.status == 401) ModelPermissions()
                else ModelPermissions.allowAll()
            } catch (e: Exception) {
                println("WARN: Could not read permissions for ${it.key}.")
                e.printStackTrace()
                ModelPermissions.allowAll()
            }
        }
    }.awaitAll().associate { it }
//    mapOf()
}
private operator fun SerialDescriptor.get(name: String): SerialDescriptor? {
    val i = this.getElementIndex(name)
    if(i >= 0) return this.getElementDescriptor(i)
    return null
}
private fun KSerializer<*>.printDescriptorBetter(): String = descriptor.serialName + typeParametersSerializersOrNull()?.joinToString(prefix = "<", postfix = ">") { it.printDescriptorBetter() }.orEmpty()
private fun KSerializer<*>.printDescriptorNested(label: String, tab: Int = 0) {
    println("${"  ".repeat(tab)}$label: ${if(this is WrappingSerializer<*, *>) this.to.descriptor.serialName else descriptor.serialName}")
    if(tab > 3) return
    fields?.forEach { prop ->
        prop.serializer.printDescriptorNested(prop.name, tab + 1)
    }
}
val adminServer = remember {
    try {
        val s = ExternalLightningServer(serverSchema(), adminSettings().liveData)
        s.page = label@{ type, id ->
            type as ExternalLightningServer.ModelInfo<UnknownModel, UnknownId>
            val idAsString = DefaultUriFormat.encodeToString(type.idserializer, id as UnknownId)
            return@label {
                DetailAdminPage(
                    collectionName = s.models.entries.single { (_, it) -> it.serializer.descriptor.serialName == type.serializer.descriptor.serialName }.key,
                    itemId = idAsString
                )
            }
        }
        s
    } catch (e: Exception) {
        throw e
    }
}
/** Who the admin is signed in as; null when signed out or when the server won't say. */
private val adminSignedIn: Reactive<SignedIn?> = rememberSuspending {
    val auth = adminAuthentication() ?: return@rememberSuspending null
    val subject = adminServer().authEndpoints(auth).subjects[auth.subjectPath] as? LiveAuthClientEndpoints<*, *>
        ?: return@rememberSuspending null
    try {
        SignedIn(subject.subjectSerializer.descriptor.serialName, subject.getSelf()._id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        println("WARN: Could not read who is signed in, so \"is me\" filters aren't offered. $e")
        null
    }
}

val adminFormModule = remember {
    adminServer().formModule(adminAuthentication()).also {
        it.signedIn = adminSignedIn()
        val settings = adminSettings()
        if (settings.showHiddenFields) {
            it.visibilitySettings.forEach { (fqn, visibility) ->
                it.visibilitySettings[fqn] = visibility.coerceAtLeast(FieldVisibility.READ)
            }
        }
        if (settings.editAllFields) {
            it.visibilitySettings.keys.forEach { fqn ->
                it.visibilitySettings[fqn] = FieldVisibility.EDIT
            }
            it.savedIdsEditable = true
        }
        if (settings.showAlternativeEditOptions) {
            it.enableRendererSwitching = true
        }
        if (settings.fieldsInDeclaredOrder) {
            it.fieldOrder = FieldOrder.Declared
        }
    }
}
val adminFormModuleCreate = remember {
    adminFormModule().copy().also {
        it.visibilitySettings["com.lightningkite.services.data.Denormalized"] = FieldVisibility.HIDDEN
    }
}
