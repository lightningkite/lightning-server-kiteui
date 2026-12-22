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
    fun typingKeepsTheEditorBeingTypedInto() {
        val list = Signal(listOf("one"))
        val set = Signal(setOf("two"))
        val map = Signal(mapOf("first" to "three"))
        lateinit var root: Element
        uiTest(content = {
            col {
                root = this
                form(module, ListSerializer(String.serializer()), list)
                form(module, SetSerializer(String.serializer()), set)
                form(module, MapSerializer(String.serializer(), String.serializer()), map)
            }
        }) {
            val inputs = root.descendants().filterIsInstance<TextInput>().toList()
            assertEquals(4, inputs.size, snapshot())
            for (text in listOf("one", "two", "first", "three")) {
                setValue(assertNotNull(findWithAction(text, "setValue"), snapshot()).path, "$text!")
            }
            waitFor(description = "the text to be written") {
                list.value == listOf("one!") && set.value == setOf("two!") && map.value == mapOf("first!" to "three!")
            }
            assertEquals(inputs, root.descendants().filterIsInstance<TextInput>().toList())
        }
    }

    @Test
    fun typingAMapsKeyThroughAnotherKeyKeepsBothEntries() {
        val map = Signal(mapOf("ab" to "one", "abcd" to "two"))
        uiTest(content = { form(module, MapSerializer(String.serializer(), String.serializer()), map) }) {
            setValue(assertNotNull(findWithAction("abcd", "setValue"), snapshot()).path, "ab")
            waitForText("two")
            val second = findWithAction("two", "setValue")
            assertNotNull(second, "the entry being edited is still there:\n${snapshot()}")
            assertNotNull(findWithAction("one", "setValue"), snapshot())
        }
    }

    @Test
    fun typingASetsItemThroughAnotherItemKeepsBoth() {
        val set = Signal(setOf("ab", "abcd"))
        uiTest(content = { form(module, SetSerializer(String.serializer()), set) }) {
            setValue(assertNotNull(findWithAction("abcd", "setValue"), snapshot()).path, "ab")
            waitFor(description = "the edit to be handled") { findWithAction("abcd", "setValue") == null }
            assertEquals(2, Regex("\"ab\"").findAll(snapshot()).count(), snapshot())
        }
    }

    @Test
    fun removingAnInvalidItemRemovesItsIssue() {
        val roster = Signal(ValidationTestRoster(listOf(ValidationTestMember("Ann"), ValidationTestMember("x".repeat(12)))))
        val validated = roster.validated()
        uiTest(content = { with(module) { fieldForm(validated, ValidationTestRoster.members) } }) {
            waitFor(description = "the issue") { validated.issues.awaitOnce().isNotEmpty() }
            roster.value = ValidationTestRoster(listOf(ValidationTestMember("Ann")))
            waitFor(description = "the removed item's issue to go") { validated.issues.awaitOnce().isEmpty() }
        }
    }

    @Test
    fun aProblemInAMapsValueIsReported() {
        val map = Signal(mapOf("a" to 1))
        val validated = map.validated()
        uiTest(content = { module.form(RenderContext(MapSerializer(String.serializer(), Int.serializer())), validated)() }) {
            setValue(assertNotNull(findWithAction("1", "setValue"), snapshot()).path, "1.5")
            waitFor(description = "the issue") { validated.issues.awaitOnce().isNotEmpty() }
        }
    }

    @Test
    fun aProblemInASetsItemIsReported() {
        val set = Signal(setOf(1))
        val validated = set.validated()
        uiTest(content = { module.form(RenderContext(SetSerializer(Int.serializer())), validated)() }) {
            setValue(assertNotNull(findWithAction("1", "setValue"), snapshot()).path, "1.5")
            waitFor(description = "the issue") { validated.issues.awaitOnce().isNotEmpty() }
        }
    }

    @Test
    fun anAddedItemStartsWithoutTheRemovedOnesText() {
        val list = Signal(listOf(1, 2))
        uiTest(content = { form(module, ListSerializer(Int.serializer()), list) }) {
            setValue(assertNotNull(findWithAction("2", "setValue"), snapshot()).path, "2.5")
            waitForText("2.5")
            list.value = listOf(1)
            waitFor(description = "the item to go") { findWithAction("2.5", "setValue") == null }
            list.value = listOf(1, 9)
            waitFor(description = "the new item") { findWithAction("9", "setValue") != null }
        }
    }

    @Test
    fun removingAnItemDoesNotLeaveItsTextOnTheNext() {
        val list = Signal(listOf(1, 2))
        val validated = list.validated()
        uiTest(content = { module.form(RenderContext(ListSerializer(Int.serializer())), validated)() }) {
            setValue(assertNotNull(findWithAction("1", "setValue"), snapshot()).path, "1.5")
            waitFor(description = "the issue") { validated.issues.awaitOnce().isNotEmpty() }
            list.value = listOf(2)
            waitFor(description = "the item after it") { findWithAction("2", "setValue") != null }
            waitFor(description = "the issue to go") { validated.issues.awaitOnce().isEmpty() }
        }
    }

    @Test
    fun cancellingBringsBackASetWithADuplicateTyped() {
        val set = Signal(setOf("ab", "abc"))
        uiTest(content = { form(module, SetSerializer(String.serializer()), set) }) {
            setValue(assertNotNull(findWithAction("abc", "setValue"), snapshot()).path, "abd")
            waitFor(description = "the edit to be written") { "abd" in set.value }
            setValue(assertNotNull(findWithAction("abd", "setValue"), snapshot()).path, "ab")
            waitFor(description = "the edit to be handled") { findWithAction("abd", "setValue") == null }
            set.value = setOf("ab", "abc")
            waitFor(description = "the old items") { findWithAction("abc", "setValue") != null }
        }
    }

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
