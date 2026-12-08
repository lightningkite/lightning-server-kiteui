package com.lightningkite.optics

import com.lightningkite.lightningserver.db.runTest2
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.lensing.validation.issues
import com.lightningkite.reactive.lensing.validation.validated
import com.lightningkite.services.data.EmailAddress
import com.lightningkite.services.data.toEmailAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class LensWithBufferTest {
    @Test
    fun unreadableInputStaysInTheBufferAndItsIssueGoesAwayWithItsEditor() = runTest2 {
        val stored = Signal<EmailAddress?>(null)
        val root = stored.validated()
        val text = root.asString()
        val stopWatchingIssues = root.issues.addListener {}
        val stopEditing = text.addListener {}

        text.set("not an email")
        assertEquals(null, stored.value)
        assertEquals("not an email", text.state.raw)
        assertEquals(listOf(false), root.issues.state.raw.map { it.setValue })

        stopEditing()
        assertEquals(emptyList(), root.issues.state.raw)
        stopWatchingIssues()
    }

    @Test
    fun validInputWritesThroughAndClearsTheIssue() = runTest2 {
        val stored = Signal<EmailAddress?>(null)
        val root = stored.validated()
        val text = root.asString()
        val stopWatchingIssues = root.issues.addListener {}
        val stopEditing = text.addListener {}

        text.set("not an email")
        text.set("a@b.com")
        assertEquals("a@b.com".toEmailAddress(), stored.value)
        assertEquals(emptyList(), root.issues.state.raw)

        stopEditing()
        stopWatchingIssues()
    }
}
