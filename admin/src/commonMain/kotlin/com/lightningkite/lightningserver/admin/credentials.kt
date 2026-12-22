package com.lightningkite.lightningserver.admin

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.fetch
import com.lightningkite.kiteui.forms.ChoiceKey
import com.lightningkite.kiteui.forms.FieldOrder
import com.lightningkite.kiteui.forms.FieldVisibility
import com.lightningkite.kiteui.forms.FormModule
import com.lightningkite.kiteui.forms.Place
import com.lightningkite.kiteui.forms.RendererId
import com.lightningkite.kiteui.forms.RendererMatch
import kotlinx.serialization.descriptors.StructureKind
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
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.MutableReactiveValue
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.core.rememberSuspending
import com.lightningkite.reactive.extensions.flatten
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

/** By server URL, like [savedViews].  Kept in this browser only. */
private val credentialsByServer = PersistentProperty<Map<String, AdminCredentials>>("credentialsByServer", mapOf())

fun credentialsFor(serverUrl: String): MutableReactiveValue<AdminCredentials?> = credentialsByServer.lens(
    get = { it[serverUrl] },
    modify = { all, credentials -> if (credentials == null) all - serverUrl else all + (serverUrl to credentials) },
)

/** For the server at [serverUrl]. */
val adminCredentials: MutableReactive<AdminCredentials?> = remember { credentialsFor(serverUrl()) }.flatten()
val adminAuthentication = remember {
    // Not serverUrl's, which may already be another server's while this one is still loaded.
    val c = credentialsFor(adminServer().url)() ?: return@remember null
    if(c.session == null) return@remember null
    LightningServerAuthentication(
        subject = adminServer().authEndpoints(null).subjects[c.userType ?: return@remember null]!!,
        subjectPath = c.userType,
        c.session
    )
}
private val loadedSchema = rememberSuspending {
    val url = serverUrl()
    url to DefaultJson.decodeFromString(LightningServerKSchema.serializer(), fetch("$url/meta/kschema").text())
}
val serverSchema = remember { loadedSchema().second }

@Serializable
data class AdminSettings(
    val showHiddenFields: Boolean = false,
    val editAllFields: Boolean = false,
    val developerRenderers: Boolean = false,
    val fieldsInDeclaredOrder: Boolean = false,
    /** A record's related records are listed on its page when there are at most this many; 0 shows only links. */
    val inlineRelatedUpTo: Int = 10,
    val showEndpoints: Boolean = false,
    val unlockDestructiveActions: Instant? = null,
    val liveData: Boolean = true,
    /** On a wide window, a list opens the selected record beside it instead of in its place. */
    val sideBySide: Boolean = true,
    /** How each list, section and field was last chosen to be shown: the form module's [FormModule.remembered]. */
    val rendererChoices: Map<ChoiceKey, RendererId> = emptyMap(),
)

val adminSettings = PersistentProperty("adminSettings", AdminSettings())
val unlockDestructiveActions = remember {
    nowByMinute() < (adminSettings().unlockDestructiveActions ?: Instant.DISTANT_PAST) + 30.minutes
}
/**
 * What the signed-in user may do with each collection, loaded once per sign-in for the screens and the form module
 * alike; a failure where they couldn't be loaded.
 */
val loadedPermissions: Reactive<Map<String, Result<ModelPermissions<UnknownModel>>>> = rememberSuspending {
    val auth = adminAuthentication()
    adminServer().models.entries.map { (collection, model) ->
        async {
            collection to try {
                @Suppress("UNCHECKED_CAST")
                Result.success(model.cache(auth).uncached.permissions() as ModelPermissions<UnknownModel>)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("WARN: Could not load your permissions for $collection, so its records are read-only. $e")
                Result.failure(e)
            }
        }
    }.awaitAll().toMap()
}

/** [loadedPermissions] of [collection]; nothing allowed while they load or when they couldn't be loaded. */
fun ReactiveContext.permissionsOf(collection: String): ModelPermissions<UnknownModel> =
    loadedPermissions()[collection]?.getOrNull() ?: ModelPermissions()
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
// Each read only the settings it uses, so changing another (side by side, related rows, a renderer choice) doesn't
// rebuild open forms.
private val liveDataSetting = remember { adminSettings().liveData }
private val rendererChoices = adminSettings.lens(get = { it.rendererChoices }, modify = { o, it -> o.copy(rendererChoices = it) })
private val formSettings = remember {
    val all = adminSettings()
    AdminSettings(
        showHiddenFields = all.showHiddenFields,
        editAllFields = all.editAllFields,
        developerRenderers = all.developerRenderers,
        fieldsInDeclaredOrder = all.fieldsInDeclaredOrder,
    )
}

val adminServer = remember {
    try {
        val (url, schema) = loadedSchema()
        val s = ExternalLightningServer(schema, liveDataSetting(), url = url)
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

// Outside `adminFormModule`'s `remember` on purpose: inside one, `awaitOnce()` is ReactiveContext's deprecated
// `once()`, which throws ReactiveLoading rather than waiting while the permissions load.
private suspend fun awaitPermissionsOf(collection: String): ModelPermissions<UnknownModel> =
    loadedPermissions.awaitOnce().getValue(collection).getOrThrow()

val adminFormModule = remember {
    adminServer().formModule(adminAuthentication(), ::awaitPermissionsOf).also {
        it.signedIn = adminSignedIn
        it.remembered = rendererChoices
        it.register(RendererMatch(requireKinds = setOf(StructureKind.CLASS)), Place.Detail, RecordPage)
        val settings = formSettings()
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
        if (settings.developerRenderers) {
            it.offerDeveloperRenderers = true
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
