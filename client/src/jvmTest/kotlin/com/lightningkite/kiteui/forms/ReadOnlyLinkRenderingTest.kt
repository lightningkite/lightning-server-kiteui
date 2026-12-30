package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.px
import com.lightningkite.kiteui.navigation.PageNavigator
import com.lightningkite.kiteui.navigation.Routes
import com.lightningkite.kiteui.navigation.pageNavigator
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.kiteui.views.direct.ExternalLink
import com.lightningkite.kiteui.views.direct.Frame
import com.lightningkite.kiteui.views.direct.Link
import com.lightningkite.kiteui.views.direct.col
import com.lightningkite.kiteui.views.padding
import com.lightningkite.reactive.core.Constant
import com.lightningkite.services.data.EmailAddress
import com.lightningkite.services.data.PhoneNumber
import com.lightningkite.services.data.toEmailAddress
import com.lightningkite.services.data.toPhoneNumber
import com.lightningkite.services.database.serializableAnnotations
import com.lightningkite.services.files.ServerFile
import kotlinx.serialization.KSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.uuid.Uuid

/** A link is padded by default, which would set it in from the fields around it. */
class ReadOnlyLinkRenderingTest {
    @Test
    fun anEmailsLinkIsNotPadded() {
        uiTest(content = {
            col {
                val email = RenderContext(EmailAddress.serializer(), place = Place.Block)
                with(FormModule()) { with(EmailLinkViewRenderer) { this@col.view(email, Constant("ann@example.com".toEmailAddress())) } }
                assertEquals(0.px, assertIs<ExternalLink>(children.single()).padding)
            }
        }) {
            waitForText("ann@example.com")
        }
    }

    @Test
    fun aPhoneNumbersLinkIsNotPadded() {
        uiTest(content = {
            col {
                val phone = RenderContext(PhoneNumber.serializer(), place = Place.Block)
                with(FormModule()) { with(PhoneLinkRenderer) { this@col.view(phone, Constant("8015551234".toPhoneNumber())) } }
                assertEquals(0.px, assertIs<ExternalLink>(children.single()).padding)
            }
        }) {
            waitForText("8015551234")
        }
    }

    @Test
    fun aFilesLinkIsNotPadded() {
        uiTest(content = {
            col {
                val file = RenderContext(ServerFile.serializer(), place = Place.Block)
                with(FormModule()) { with(FileLinkViewRenderer) { this@col.view(file, Constant(ServerFile("https://files.example.com/a.png"))) } }
                val (_, link) = assertIs<Frame>(children.single()).children
                assertEquals(0.px, assertIs<ExternalLink>(link).padding)
            }
        }) {
            waitForText("a.png")
        }
    }

    @Test
    fun aReferencesLinkIsNotPadded() {
        val module = FormModule().apply {
            defaults()
            types = listOf(TypeInfo(FkTestUser.serializer(), cache = { error("cache not exercised") }, page = { null }, renderToString = { "Ann" }))
        }
        @Suppress("UNCHECKED_CAST")
        val captain = RenderContext(
            RefTestTeam.captain.serializer as KSerializer<Any?>,
            RefTestTeam.captain.serializableAnnotations,
            place = Place.Block,
        )
        uiTest(content = {
            // A link needs a navigator, which an app's root sets up.
            context.pageNavigator = PageNavigator { Routes(listOf(), mapOf()) }
            col {
                with(module) { with(ReferenceRenderer) { this@col.view(captain, Constant(Uuid.random())) } }
                assertEquals(0.px, assertIs<Link>(children.single()).padding)
            }
        }) {
            waitForText("Ann")
        }
    }
}
