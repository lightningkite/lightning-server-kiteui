package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.FileReference
import com.lightningkite.kiteui.models.Icon
import com.lightningkite.kiteui.models.ImageLocal
import com.lightningkite.kiteui.models.ImageRemote
import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.requestFile
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.kiteui.views.expanding
import com.lightningkite.kiteui.views.direct.icon
import com.lightningkite.reactive.lensing.validation.MutableValidated
import com.lightningkite.reactive.context.invoke
import com.lightningkite.kiteui.views.fieldTheme
import kotlinx.serialization.builtins.nullable
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.ModelPermissions
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.KSerializer

// A blank location (the default for a new non-null ServerFile) means no file; loading it as an image spins forever.
private fun ServerFile?.url(): String? = this?.location?.takeUnless { it.isBlank() }

private fun ServerFile?.fileName(): String? = url()?.substringAfterLast('/')?.substringBefore('?')

/** A file as its name, for a cell. */
internal object FileNameViewRenderer : ViewRenderer<ServerFile> {
    override val id = RendererId("file-name")
    override val name = "File name"
    override val intent = "Names the file, without a preview."
    override fun width(context: RenderContext<ServerFile>, module: FormModule): Dimension = 12.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<ServerFile>, value: Reactive<ServerFile>) {
        text { ::content { value().fileName() ?: "No file" } }
    }

    override suspend fun exportTexts(context: RenderContext<ServerFile>, values: List<ServerFile>, module: FormModule): List<String> =
        values.map { it.url() ?: "" }
}

/** A file as a link with a preview. */
internal object FileLinkViewRenderer : ViewRenderer<ServerFile> {
    override val id = RendererId("file")
    override val name = "File"
    override val intent = "Links to the file, with a preview."
    override fun width(context: RenderContext<ServerFile>, module: FormModule): Dimension = 12.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<ServerFile>, value: Reactive<ServerFile>) {
        frame {
            text {
                ::shown { value().url() == null }
                content = "No file"
            }
            unpadded.externalLink {
                newTab = true
                ::shown { value().url() != null }
                ::to { value().url() ?: "" }
                row {
                    sizeConstraints(width = 3.rem, height = 3.rem).card.unpadded.frame {
                        centered.icon(Icon.download, "File")
                        image {
                            ::source { value().url()?.let(::ImageRemote) }
                        }
                    }
                    centered.expanding.text {
                        ellipsis = true
                        wraps = false
                        ::content { value().fileName() ?: "" }
                    }
                }
            }
        }
    }

}

/** A file as a link with a preview, uploaded through [FormModule.fileUpload] when that is set. */
internal object UploadEditRenderer : EditRenderer<ServerFile?> {
    override val id = RendererId("upload")
    override val name = "Upload"
    override val intent = "Shows the file with a preview, and uploads a new one."
    override fun width(context: RenderContext<ServerFile?>, module: FormModule): Dimension = 20.rem

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<ServerFile?>, value: MutableValidated<ServerFile?>) {
        // The parts are padded rather than the row, and the preview is a line high, to be as tall as a text field.
        fieldTheme.unpadded.row {
            gap = 0.px
            val localFile = Signal<FileReference?>(null)
            centered.expanding.padded.text {
                ::shown { value().url() == null }
                content = "No file"
            }
            expanding.padded.externalLink {
                newTab = true
                ::shown { value().url() != null }
                ::to { value().url() }
                row {
                    centered.sizeConstraints(width = 1.25.rem, height = 1.25.rem).card.unpadded.frame {
                        centered.icon(Icon.download.resize(1.rem), "File")
                        image {
                            ::source { localFile()?.let(::ImageLocal) ?: value().url()?.let(::ImageRemote) }
                        }
                    }
                    centered.expanding.text {
                        ellipsis = true
                        wraps = false
                        ::content { value().fileName() ?: "" }
                    }
                }
            }
            centered.button {
                ::shown { module.fileUpload != null }
                icon(Icon.upload.resize(1.rem), "Upload")
                val rContext = this.context  // The button's element context, not the RenderContext parameter
                onClick {
                    val fileUpload = module.fileUpload ?: return@onClick
                    rContext.requestFile()?.let { fileRef ->
                        localFile.set(fileRef)
                        value set fileUpload(fileRef)
                    }
                }
            }
            centered.button {
                ::shown { context.serializer.descriptor.isNullable && value() != null }
                icon(Icon.close.resize(1.rem), "Remove")
                onClick {
                    localFile.set(null)
                    value set null
                }
            }
        }
    }
}

/**
 * Type info for foreign key resolution.
 *
 * Provides all the metadata needed to render and interact with foreign key references.
 *
 * @property serializer KSerializer for the referenced type
 * @property cache Function to access the ModelCache for this type
 * @property page Function to get a navigation page for viewing an instance by ID
 * @property renderToString Function to convert an ID to a display string
 */
public class TypeInfo<T : HasId<ID>, ID : Comparable<ID>>(
    public val serializer: KSerializer<T>,
    public val cache: () -> com.lightningkite.lightningserver.db.ModelCache<T, ID>,
    public val page: (ID) -> (() -> Page)?,
    public val renderToString: suspend (ID) -> String,
    /** What the signed-in user may do with this type. Defaults to asking the server through [cache]. */
    public val permissions: suspend () -> ModelPermissions<T> = { cache().uncached.permissions() },
)

internal fun FormModule.registerServerFile() {
    register(RendererMatch.type(ServerFile.serializer()), Place.Line, FileNameViewRenderer)
    register(RendererMatch.type(ServerFile.serializer()), Place.Block, FileLinkViewRenderer)
    // Upload edits a file and an optional one alike, offering Remove only for the optional one.
    @Suppress("UNCHECKED_CAST")
    register(RendererMatch.type(ServerFile.serializer()), UploadEditRenderer as EditRenderer<ServerFile>)
    register(RendererMatch.type(ServerFile.serializer().nullable), UploadEditRenderer)
}
