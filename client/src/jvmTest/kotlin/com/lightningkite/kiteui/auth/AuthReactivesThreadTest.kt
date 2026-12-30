package com.lightningkite.kiteui.auth

import com.lightningkite.kiteui.models.Theme
import com.lightningkite.kiteui.models.flat2
import com.lightningkite.kiteui.models.turns
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.kiteui.navigation.Routes
import com.lightningkite.kiteui.ssr.SsrRouter
import com.lightningkite.kiteui.testing.UiTestScope
import com.lightningkite.kiteui.testing.uiTest
import com.lightningkite.lightningserver.auth.AuthEndpoints
import com.lightningkite.lightningserver.sessions.*
import com.lightningkite.lightningserver.sessions.proofs.*
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.database.HasId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.time.Clock.System.now
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

/**
 * The reactive graph belongs to the UI thread.  A server response can resume on any thread (an in-process test
 * server, a JVM HTTP client), and a component's own reactives must still report back on the UI thread, or they run
 * listeners concurrently with the UI's calculations.  That race showed up as a ReactiveReentrancyException after
 * entering the login code.
 */
class AuthReactivesThreadTest {
    private val checked = CompletableDeferred<ProofsCheckResult<String>>()

    private val subject = object : AuthClientEndpoints<HasId<String>, String> {
        override suspend fun checkProofs(input: List<Proof>): ProofsCheckResult<String> = checked.await()
        override suspend fun getTokenSimple(input: String): String = TODO()
        override suspend fun getSelf(): HasId<String> = TODO()
        override suspend fun logIn(input: List<Proof>): IdAndAuthMethods<String> = TODO()
        override suspend fun logInV2(input: LogInRequest): IdAndAuthMethods<String> = TODO()
        override suspend fun getTokenFromCookie(): String = TODO()
        override suspend fun setRefreshTokenCookie(input: String) = TODO()
        override suspend fun authRequirements(): AuthRequirements = TODO()
        override suspend fun terminateSession() = TODO()
        override suspend fun terminateSession(sessionId: Uuid) = TODO()
    }

    private val endpoints = AuthEndpoints(subjects = mapOf("User" to subject))

    private suspend fun UiTestScope.assertAuthResultReportsOnTheUiThread(proofs: Signal<List<Proof>>, authResult: Reactive<*>) {
        val uiThread = Thread.currentThread()
        val reportedOn = ArrayList<Thread>()
        authResult.addListener { reportedOn += Thread.currentThread() }

        proofs.value = listOf(Proof("email", property = "email", value = "someone@example.com", at = now(), signature = "", expiresAt = now() + 15.minutes))
        val result = ProofsCheckResult(id = "id", options = listOf(), strengthRequired = 1, maxExpiration = now() + 7.days, readyToLogIn = true)
        Thread { checked.complete(result) }.apply { start(); join() }
        waitFor(description = "the proofs to be checked") { authResult.state.ready }

        assertEquals(listOf(uiThread, uiThread), reportedOn)
    }

    @Test
    fun authComponent() = uiTest {
        val component = AuthComponent(endpoints, knownDeviceLocalStorageName = null) {}
        assertAuthResultReportsOnTheUiThread(component.proofs, component.authResult)
    }

    /** A server has no main thread. */
    @Test
    fun authComponentRendersOnAServer() = runBlocking<Unit> {
        val router = SsrRouter(Routes(parsers = listOf(), renderers = mapOf()), Theme.flat2("test", 0.6.turns))
        val page = Page.Direct("Login") { AuthComponent(endpoints, knownDeviceLocalStorageName = null) {}.render(this) }
        assertContains(router.renderPageWithPreload(page), "<input")
    }

    @Test
    fun reAuthComponent() = uiTest {
        val component = ReAuthComponent(endpoints, subjectId = "id", knownDeviceLocalStorageName = null) {}
        assertAuthResultReportsOnTheUiThread(component.proofs, component.authResult)
    }

    @Test
    fun securityComponent() {
        val answered = CompletableDeferred<Unit>()
        val resumedOn = ArrayList<Thread>()
        val backupCode = object : ProofClientEndpoints.BackupCode {
            override suspend fun established(): Boolean {
                answered.await()
                resumedOn += Thread.currentThread()
                return true
            }
            override suspend fun proveBackupCode(input: IdentificationAndPassword): Proof = TODO()
            override suspend fun clearCodes() = TODO()
            override suspend fun resetCodes(): List<String> = TODO()
        }
        uiTest(content = {
            val component = SecurityComponent(endpoints, subjectId = "id") { SecurityComponent.Elevated() }
            component.elevated.value = SecurityComponent.Elevated(backupCode = backupCode)
            component.render(this)
        }) {
            val uiThread = Thread.currentThread()
            Thread { answered.complete(Unit) }.apply { start(); join() }
            waitFor(description = "the backup codes to be checked") { resumedOn.isNotEmpty() }

            assertEquals(listOf(uiThread), resumedOn)
        }
    }
}
