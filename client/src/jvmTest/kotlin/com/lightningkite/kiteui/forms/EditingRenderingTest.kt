package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.ImageRemote
import com.lightningkite.kiteui.models.ImageSource
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.Element
import com.lightningkite.kiteui.views.ElementWithChildren
import com.lightningkite.kiteui.views.direct.ImageView
import com.lightningkite.kiteui.views.direct.TextInput
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.kiteui.views.direct.frame
import com.lightningkite.kiteui.views.l2.submitAttempted
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Typing into generated editors: what is written back, and that the editor being typed into stays. */
class EditingRenderingTest {
    private val module = FormModule().apply { defaults() }

    @Test
    fun aFailedUploadDoesNotLookUploaded() {
        val file = Signal<ServerFile?>(ServerFile("https://example.com/old.png"))
        val refusing = FormModule().apply { defaults(); fileUpload = { throw IllegalStateException("The upload failed") } }
        lateinit var root: Element
        uiTest(content = { frame { root = this; form(refusing, ServerFile.serializer().nullable, file) } }) {
            mockFile(byteArrayOf(1), "image/png", "new.png")
            val upload = snapshot().lines().first { "Button [click]" in it }.trim().substringBefore(":")
            click(upload)
            assertEquals(1, Regex("RequestFile").findAll(mockCalls()).count(), mockCalls() + snapshot())
            val image = root.descendants().filterIsInstance<ImageView>().single()
            assertEquals<ImageSource?>(ImageRemote("https://example.com/old.png"), image.source)
        }
    }

    private fun Element.descendants(): Sequence<Element> = sequenceOf(this) + (this as? ElementWithChildren)?.children.orEmpty().asSequence().flatMap { it.descendants() }

    private fun <T> issuesAfterTyping(serializer: KSerializer<T>, initial: T, typed: String): Pair<T, List<String>> {
        val value = Signal(initial)
        val validated = value.validated()
        lateinit var issues: List<String>
        uiTest(content = {
            col {
                context.submitAttempted.value = true
                module.form(RenderContext(serializer), validated)()
            }
        }) {
            setValue(assertNotNull(findWithAction(initial.toString(), "setValue"), snapshot()).path, typed)
            waitFor(description = "the number to be handled") { value.value != initial || validated.issues.awaitOnce().isNotEmpty() }
            issues = validated.issues.awaitOnce().map { it.summary }
        }
        return value.value to issues
    }

    @Test
    fun aNumberTooBigForItsFieldIsRefused() {
        assertEquals(7 to listOf("Must be from -2147483648 to 2147483647"), issuesAfterTyping(Int.serializer(), 7, "3000000000"))
    }
}
