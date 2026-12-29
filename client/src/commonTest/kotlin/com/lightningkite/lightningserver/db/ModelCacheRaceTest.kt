package com.lightningkite.lightningserver.db

import com.lightningkite.kiteui.ConnectionException
import com.lightningkite.kiteui.ConnectivityGate
import com.lightningkite.kiteui.runRequest
import com.lightningkite.kiteui.suppressConnectivityIssues
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Constant
import com.lightningkite.reactive.core.Signal
import com.lightningkite.services.database.*
import com.lightningkite.services.database.optics.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** What [ModelCache] and [ModelDraft] hold when changes overlap requests, which the server answers in any order. */
class ModelCacheRaceTest {

    /** Reads and changes rows when a request arrives, then takes [answerDelay] to answer. */
    private class SlowAnswersMock(scope: CoroutineScope) :
        ClientModelRestEndpointsPlusUpdatesWebSocketMock<LargeTestModel, Uuid>(scope, delayAmount = Duration.ZERO) {
        var answerDelay: Duration = 100.milliseconds
        var fails: Boolean = false

        /** How long a request travels. The server never hears of one that is cancelled before it arrives. */
        var travelTime: Duration = Duration.ZERO
        val writes: MutableList<Modification<LargeTestModel>> = mutableListOf()
        val queries: MutableList<Query<LargeTestModel>> = mutableListOf()

        private suspend fun <R> answering(action: suspend () -> R): R {
            val delay = answerDelay
            val failing = fails
            delay(travelTime)
            val answer = if (failing) null else action()
            delay(delay)
            if (failing) throw ConnectionException("down")
            @Suppress("UNCHECKED_CAST")
            return answer as R
        }

        override suspend fun query(input: Query<LargeTestModel>): List<LargeTestModel> {
            queries += input
            return answering { super.query(input) }
        }

        override suspend fun modify(id: Uuid, input: Modification<LargeTestModel>): LargeTestModel {
            writes += input
            return answering { super.modify(id, input) }
        }

        override suspend fun upsert(id: Uuid, input: LargeTestModel): LargeTestModel = answering { super.upsert(id, input) }

        override suspend fun delete(id: Uuid): Unit = answering { super.delete(id) }

        override suspend fun insertBulk(input: List<LargeTestModel>): List<LargeTestModel> = answering { super.insertBulk(input) }

        override suspend fun bulkDelete(input: Condition<LargeTestModel>): Int = answering { super.bulkDelete(input) }

        override suspend fun bulkModify(input: MassModification<LargeTestModel>): Int {
            delay(travelTime)
            return super.bulkModify(input)
        }
    }

    private fun CoroutineScope.fixture(vararg rows: LargeTestModel): Pair<SlowAnswersMock, ModelCache<LargeTestModel, Uuid>> {
        val mock = SlowAnswersMock(this)
        mock.data.putAll(rows.associateBy { it._id })
        return mock to ModelCache(mock, LargeTestModel.serializer(), scope = this)
    }

    private val byInt get() = sort<LargeTestModel> { it.int.ascending() }

    // Drafts

    @Test fun textTypedDuringASaveIsKept() = runTest2 {
        val row = LargeTestModel(string = "a")
        val (mock, cache) = backgroundScope.fixture(row)
        val draft = Constant(cache.ref(row._id)).draftOrThrow()
        backgroundScope.reactive { draft() }
        delay(1.seconds)

        draft.valueSet(row.copy(string = "ab"))
        val publish = async { draft.publish() }
        delay(50.milliseconds)
        assertTrue(draft.changesMade.awaitOnce(), "the save hasn't finished")
        draft.valueSet(draft.awaitOnce().copy(string = "abc"))

        assertEquals("ab", publish.await().string)
        assertEquals("abc", draft.awaitOnce().string)
        assertTrue(draft.changesMade.awaitOnce())

        draft.publish()
        assertEquals("abc", mock.data[row._id]?.string)
        assertFalse(draft.changesMade.awaitOnce())
    }

    @Test fun typingBackToTheOldTextDuringASaveIsKept() = runTest2 {
        val row = LargeTestModel(string = "a")
        val (mock, cache) = backgroundScope.fixture(row)
        val draft = Constant(cache.ref(row._id)).draftOrThrow()
        backgroundScope.reactive { draft() }
        delay(1.seconds)

        draft.valueSet(row.copy(string = "ab"))
        val publish = async { draft.publish() }
        delay(50.milliseconds)
        draft.valueSet(row)
        publish.await()

        assertEquals("a", draft.awaitOnce().string)
        draft.publish()
        assertEquals("a", mock.data[row._id]?.string)
    }

    @Test fun aFailedSaveKeepsWhatWasTypedBeforeAndDuringIt() = runTest2 {
        val row = LargeTestModel(string = "a", int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val draft = Constant(cache.ref(row._id)).draftOrThrow()
        backgroundScope.reactive { draft() }
        delay(1.seconds)

        draft.valueSet(row.copy(string = "ab"))
        mock.fails = true
        val publish = async { runCatching { draft.publish() } }
        delay(50.milliseconds)
        draft.valueSet(draft.awaitOnce().copy(int = 2))
        assertTrue(publish.await().isFailure)
        assertEquals(row.copy(string = "ab", int = 2), draft.awaitOnce())
        assertTrue(draft.changesMade.awaitOnce())

        mock.fails = false
        draft.publish()
        assertEquals(row.copy(string = "ab", int = 2), mock.data[row._id])
    }

    @Test fun textTypedWhileARecordIsCreatedIsKept() = runTest2 {
        val row = LargeTestModel(string = "a")
        val (mock, cache) = backgroundScope.fixture()
        val draft = Constant(cache.ref(row._id)).draftOrElse { row }
        backgroundScope.reactive { draft() }
        delay(1.seconds)

        val publish = async { draft.publish() }
        delay(50.milliseconds)
        draft.valueSet(row.copy(string = "ab"))
        publish.await()

        assertEquals("ab", draft.awaitOnce().string)
        draft.publish()
        assertEquals("ab", mock.data[row._id]?.string)
    }

    @Test fun editsStayWithTheRecordTheyWereMadeOn() = runTest2 {
        val first = LargeTestModel(string = "first")
        val second = LargeTestModel(string = "second")
        val (_, cache) = backgroundScope.fixture(first, second)
        val selected = Signal(cache.ref(first._id))
        val draft = selected.draftOrThrow()
        backgroundScope.reactive { draft() }
        delay(1.seconds)

        draft.valueSet(first.copy(string = "edited"))
        selected.value = cache.ref(second._id)
        delay(1.seconds)

        assertEquals("second", draft.awaitOnce().string)
    }

    // Writes to one row

    @Test fun aSaveReturnsTheRecordItSaved() = runTest2 {
        val a = LargeTestModel(string = "a")
        val b = LargeTestModel(string = "b")
        val (_, cache) = backgroundScope.fixture(a, b)
        val ref = Signal(cache.ref(a._id))
        val draft = ref.draftOrThrow()
        backgroundScope.reactive { draft() }
        delay(1.seconds)

        draft.valueSet(a.copy(string = "a2"))
        val publish = async { draft.publish() }
        delay(50.milliseconds)
        ref.value = cache.ref(b._id)

        assertEquals(a.copy(string = "a2"), publish.await())
    }

    @Test fun aSlowAnswerToAnOlderWriteDoesNotReplaceANewerOne() = runTest2 {
        val row = LargeTestModel(string = "a")
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.answerDelay = 500.milliseconds
        val older = async { ref.modify(modification { it.string assign "ab" }) }
        delay(10.milliseconds)
        mock.answerDelay = 100.milliseconds
        val newer = async { ref.modify(modification { it.string assign "abc" }) }
        older.await()
        newer.await()

        assertEquals("abc", mock.data[row._id]?.string)
        assertEquals("abc", ref.awaitOnce()?.string)
        release()
    }

    @Test fun settingBackToTheHeldValueDuringASaveIsSent() = runTest2 {
        val row = LargeTestModel(boolean = false)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        val on = async { ref.set(row.copy(boolean = true)) }
        delay(10.milliseconds)
        val off = async { ref.set(row.copy(boolean = false)) }
        on.await()
        off.await()

        assertEquals(false, mock.data[row._id]?.boolean)
        assertEquals(false, ref.awaitOnce()?.boolean)
        release()
    }

    @Test fun editingTwoFieldsAtOnceKeepsBoth() = runTest2 {
        val row = LargeTestModel(string = "a", int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        // As two fields bound to the same row write: each sends back the whole row it saw with its own part changed.
        val name = async { ref.set(row.copy(string = "b")) }
        delay(10.milliseconds)
        val number = async { ref.set(row.copy(int = 2)) }
        name.await()
        number.await()

        assertEquals(row.copy(string = "b", int = 2), mock.data[row._id])
        release()
    }

    @Test fun settingBackToTheHeldValueLeavesSomeoneElsesChangeAlone() = runTest2 {
        val row = LargeTestModel(boolean = false, int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.data[row._id] = row.copy(int = 2)
        val on = async { ref.set(row.copy(boolean = true)) }
        delay(10.milliseconds)
        val off = async { ref.set(row) }
        on.await()
        off.await()

        assertEquals(row.copy(int = 2), mock.data[row._id])
        release()
    }

    @Test fun settingBackToTheHeldValueAfterACancelledWriteIsSent() = runTest2 {
        val row = LargeTestModel(boolean = false)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        // As a bound control writes: each write cancels the one before, which may already have reached the server.
        val on = launch { ref.set(row.copy(boolean = true)) }
        delay(10.milliseconds)
        on.cancel()
        ref.set(row)

        assertEquals(false, mock.data[row._id]?.boolean)
        release()
    }

    @Test fun aWriteWaitingItsTurnIsSentThoughItsPageCloses() = runTest2 {
        val row = LargeTestModel(string = "a", int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        val page = launch {
            launch { ref.set(row.copy(string = "b")) }
            launch { ref.set(row.copy(int = 2)) }
        }
        delay(10.milliseconds)
        page.cancel()
        delay(1.seconds)

        assertEquals(row.copy(string = "b", int = 2), mock.data[row._id])
        assertEquals(row.copy(string = "b", int = 2), ref.awaitOnce())
        release()
    }

    @Test fun lettersTypedWhileAnotherWriteIsOutAreNotAllSent() = runTest2 {
        val row = LargeTestModel(string = "", int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        val number = async { ref.set(row.copy(int = 2)) }
        var typing: Job? = null
        for (text in listOf("a", "ab", "abc", "abcd", "abcde")) {
            delay(10.milliseconds)
            typing?.cancel()
            typing = launch { ref.set(row.copy(string = text)) }
        }
        number.await()
        typing?.join()
        delay(1.seconds)

        assertEquals(row.copy(string = "abcde", int = 2), mock.data[row._id])
        assertEquals(2, mock.writes.size)
        release()
    }

    @Test fun settingARowBeingDeletedBringsItBack() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        val gone = async { ref.set(null) }
        delay(10.milliseconds)
        val back = async { ref.set(row) }
        gone.await()
        back.await()

        assertEquals(row, mock.data[row._id])
        release()
    }

    @Test fun aClosedPagesEditIsNotSentAfterANewerOne() = runTest2 {
        val row = LargeTestModel(string = "", int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        val number = async { ref.set(row.copy(int = 2)) }
        delay(10.milliseconds)
        val older = async { ref.set(row.copy(string = "older")) }
        delay(10.milliseconds)
        val newer = launch { ref.set(row.copy(string = "newer")) }
        delay(10.milliseconds)
        newer.cancel()
        number.await()
        older.await()
        delay(1.seconds)
        assertEquals("newer", mock.data[row._id]?.string)

        val slow = async { ref.set(row.copy(int = 3, string = "newer")) }
        delay(10.milliseconds)
        val left = launch { ref.set(row.copy(int = 2, string = "left")) }
        delay(10.milliseconds)
        val replaced = async { ref.upsert(row.copy(string = "replaced")) }
        delay(10.milliseconds)
        left.cancel()
        slow.await()
        replaced.await()
        delay(1.seconds)
        assertEquals("replaced", mock.data[row._id]?.string)
        release()
    }

    @Test fun aCancelledModifyIsNotSent() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val first = async { cache.modify(row._id, modification { it.string assign "a" }) }
        delay(10.milliseconds)
        val cancelled = launch { cache.modify(row._id, modification { it.int assign 5 }) }
        delay(10.milliseconds)
        val last = async { cache.modify(row._id, modification { it.string assign "b" }) }
        delay(10.milliseconds)
        cancelled.cancel()
        first.await()
        last.await()
        delay(1.seconds)

        assertEquals(row.copy(string = "b"), mock.data[row._id])
        assertEquals(listOf<Modification<LargeTestModel>>(modification { it.string assign "a" }, modification { it.string assign "b" }), mock.writes)
    }

    @Test fun aFailedWriteDoesNotHideAnEarlierCancelledOne() = runTest2 {
        val row = LargeTestModel(boolean = false, int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        val on = launch { ref.set(row.copy(boolean = true)) }
        delay(10.milliseconds)
        on.cancel()
        mock.fails = true
        assertFails { ref.set(row.copy(int = 2)) }
        mock.fails = false
        ref.set(row)

        assertEquals(row, mock.data[row._id])
        release()
    }

    @Test fun aWriteOnItsWayArrivesThoughItsPageCloses() = runTest2 {
        val row = LargeTestModel(string = "a")
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.travelTime = 50.milliseconds
        var wentOn = false
        val page = launch {
            ref.set(row.copy(string = "b"))
            wentOn = true
        }
        delay(10.milliseconds)
        page.cancel()
        delay(1.milliseconds)
        assertTrue(page.isCompleted, "The page isn't cleaned up until it completes")
        delay(1.seconds)

        assertFalse(wentOn, "The page went on after it was closed")
        assertEquals("b", mock.data[row._id]?.string)
        assertEquals("b", ref.awaitOnce()?.string)
        release()
    }

    @Test fun aWriteThatSuppressesConnectivityIssuesFailsAtOnceWhenOffline() = runTest2 {
        val gate = ConnectivityGate(scope = { backgroundScope })
        val offline = object : ClientModelRestEndpointsPlusUpdatesWebSocketMock<LargeTestModel, Uuid>(backgroundScope) {
            override suspend fun modify(id: Uuid, input: Modification<LargeTestModel>): LargeTestModel {
                gate.runRequest("modify") { throw ConnectionException("offline") }
                error("unreachable")
            }
        }
        val cache = ModelCache(offline, LargeTestModel.serializer(), scope = backgroundScope)

        assertFailsWith<ConnectionException> {
            withTimeout(1.seconds) {
                suppressConnectivityIssues { cache.modify(Uuid.random(), modification { it.int assign 2 }) }
            }
        }
    }

    @Test fun aWriteWaitsForAnEarlierOneThatWasCancelledOnItsWay() = runTest2 {
        val row = LargeTestModel(boolean = false)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        // As a bound switch writes: turning it back off cancels turning it on.
        val on = launch { ref.set(row.copy(boolean = true)) }
        delay(10.milliseconds)
        on.cancel()
        val off = async { ref.set(row) }
        delay(10.milliseconds)
        assertEquals(1, mock.writes.size, "the server could still handle the second write first")
        off.await()

        assertEquals(false, mock.data[row._id]?.boolean)
        release()
    }

    @Test fun creatingARowAgainAfterACancelledTryIsSent() = runTest2 {
        val row = LargeTestModel(string = "a")
        val (mock, cache) = backgroundScope.fixture()
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.travelTime = 50.milliseconds
        val first = launch { ref.set(row) }
        delay(10.milliseconds)
        first.cancel()
        ref.set(row)
        delay(1.seconds)

        assertEquals(row, mock.data[row._id])
        release()
    }

    @Test fun settingARowBeingDeletedBringsItBackThoughItsPageCloses() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        launch { cache.delete(row._id) }
        delay(10.milliseconds)
        val page = launch { ref.set(row) }
        delay(10.milliseconds)
        page.cancel()
        delay(1.seconds)

        assertEquals(row, mock.data[row._id])
        release()
    }

    @Test fun settingARowToNullIsSentThoughItsPageCloses() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        val page = launch {
            launch { ref.set(row.copy(int = 2)) }
            launch { ref.set(null) }
        }
        delay(10.milliseconds)
        page.cancel()
        delay(1.seconds)

        assertEquals(null, mock.data[row._id])
        release()
    }

    @Test fun aRowBulkDeletedWhileAnAnswerIsOnItsWayStaysOut() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.answerDelay = 500.milliseconds
        launch { ref.set(row.copy(int = 2)) }
        delay(10.milliseconds)
        cache.bulkDelete(Condition.Always)
        delay(2.seconds)

        assertEquals(null, ref.awaitOnce())
        release()
    }

    @Test fun aRowBulkModifiedByIdWhileAnAnswerIsOnItsWayIsShownAsModified() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.answerDelay = 500.milliseconds
        launch { ref.set(row.copy(int = 2)) }
        delay(10.milliseconds)
        mock.answerDelay = 10.milliseconds
        cache.bulkModify(setOf(row._id), modification { it.string assign "bulk" })
        delay(1.seconds)

        assertEquals(row.copy(int = 2, string = "bulk"), ref.awaitOnce())
        release()
    }

    @Test fun aRowLearnedWhileABulkWriteIsOutIsShownAsModified() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture()
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.answerDelay = 20.milliseconds
        launch { cache.upsert(row._id, row) }
        delay(10.milliseconds)
        mock.travelTime = 50.milliseconds
        cache.bulkModify(MassModification(Condition.Always, modification { it.int assign 2 }))
        delay(1.seconds)

        assertEquals(row.copy(int = 2), ref.awaitOnce())
        release()
    }

    @Test fun rowsInsertedJustAfterABulkDeleteAreShown() = runTest2 {
        val (mock, cache) = backgroundScope.fixture(LargeTestModel(int = 1))
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(1.seconds)

        val rows = listOf(LargeTestModel(int = 2), LargeTestModel(int = 3))
        launch { cache.bulkDelete(Condition.Always) }
        delay(10.milliseconds)
        mock.answerDelay = 10.milliseconds
        cache.upsert(rows[0]._id, rows[0])
        cache.bulkInsert(listOf(rows[1]))
        delay(1.seconds)

        assertEquals(rows, list.awaitOnce())
        release()
    }

    @Test fun aSlowAnswerToABulkInsertDoesNotReplaceANewerWrite() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture()
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.answerDelay = 500.milliseconds
        launch { cache.bulkInsert(listOf(row)) }
        delay(10.milliseconds)
        mock.answerDelay = 10.milliseconds
        cache.modify(row._id, modification { it.int assign 2 })
        delay(1.seconds)

        assertEquals(row.copy(int = 2), ref.awaitOnce())
        release()
    }

    @Test fun aRowBulkDeletedWhileItsBulkInsertIsAnsweredStaysOut() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture()
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.answerDelay = 500.milliseconds
        launch { cache.bulkInsert(listOf(row)) }
        delay(10.milliseconds)
        mock.answerDelay = 10.milliseconds
        cache.bulkDelete(Condition.Always)
        delay(1.seconds)

        assertEquals(null, ref.awaitOnce())
        release()
    }

    @Test fun aSlowAnswerDoesNotReplaceANewerRowFromTheSocket() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy(10.minutes, Duration.ZERO))
        val release = ref.addListener { }
        delay(10.seconds)

        launch { cache.modify(row._id, modification { it.int assign 2 }) }
        delay(50.milliseconds)
        val changedByAnother = row.copy(int = 3)
        mock.data[row._id] = changedByAnother
        mock.change(CollectionUpdates(updates = setOf(changedByAnother)))
        delay(1.seconds)

        assertEquals(changedByAnother, ref.awaitOnce())
        release()
    }

    @Test fun aRowDeletedByAnotherWhileAWriteIsAnsweredStaysOut() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.LIVE)
        val release = list.addListener { }
        delay(20.seconds)

        launch { cache.modify(row._id, modification { it.int assign 2 }) }
        delay(50.milliseconds)
        mock.change(CollectionUpdates(remove = setOf(row._id)))
        delay(1.seconds)

        assertEquals(emptyList(), list.awaitOnce())
        release()
    }

    @Test fun aSlowAnswerToABulkInsertDoesNotReplaceANewerRowFromTheSocket() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture()
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.LIVE)
        val release = list.addListener { }
        delay(20.seconds)

        launch { cache.bulkInsert(listOf(row)) }
        delay(50.milliseconds)
        val changedByAnother = row.copy(int = 3)
        mock.change(CollectionUpdates(updates = setOf(changedByAnother)))
        delay(1.seconds)

        assertEquals(listOf(changedByAnother), list.awaitOnce())
        release()
    }

    @Test fun aRowAnotherAddsWhileABulkDeleteIsAnsweredIsShown() = runTest2 {
        val (mock, cache) = backgroundScope.fixture(LargeTestModel(int = 1))
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.LIVE)
        val release = list.addListener { }
        delay(20.seconds)

        launch { cache.bulkDelete(Condition.Always) }
        delay(50.milliseconds)
        val added = LargeTestModel(int = 2)
        mock.change(CollectionUpdates(updates = setOf(added)))
        delay(1.seconds)

        assertEquals(listOf(added), list.awaitOnce())
        release()
    }

    @Test fun hearingOfItsOwnChangeFromTheSocketDoesNotCauseARead() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val release = cache.ref(row._id, RefreshPolicy(10.minutes, Duration.ZERO)).addListener { }
        delay(10.seconds)
        val reads = mock.queries.size

        launch { cache.modify(row._id, modification { it.int assign 2 }) }
        delay(50.milliseconds)
        mock.change(CollectionUpdates(updates = setOf(row.copy(int = 2))))
        delay(1.seconds)

        assertEquals(reads, mock.queries.size)
        release()
    }

    @Test fun aBulkWriteDoesNotFailBecauseReadingItsRowsAgainDid() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.fails = true // The mock only fails what it answers slowly, which bulkModify isn't.
        assertEquals(1, cache.bulkModify(setOf(row._id), modification { it.int assign 2 }))
        release()
    }

    @Test fun aBulkWriteOnItsWayArrivesThoughItsPageCloses() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(1.seconds)

        mock.travelTime = 50.milliseconds
        val page = launch { cache.bulkModify(MassModification(Condition.Always, modification { it.int assign 2 })) }
        delay(10.milliseconds)
        page.cancel()
        delay(1.seconds)

        assertEquals(row.copy(int = 2), mock.data[row._id])
        assertEquals(row.copy(int = 2), ref.awaitOnce())
        release()
    }

    // Fetches in flight

    @Test fun rowsBulkDeletedWhileAListLoadsStayOut() = runTest2 {
        val rows = (1..3).map { LargeTestModel(int = it) }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(50.milliseconds)

        cache.bulkDelete(condition { it.int lt 3 })
        delay(10.seconds)

        assertEquals(rows.drop(2), list.awaitOnce())
        release()
    }

    @Test fun rowsBulkModifiedWhileAListLoadsAreShownAsModified() = runTest2 {
        val rows = (1..3).map { LargeTestModel(int = it) }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(50.milliseconds)

        cache.bulkModify(MassModification(Condition.Always, modification { it.string assign "changed" }))
        delay(10.seconds)

        assertEquals(listOf("changed", "changed", "changed"), list.awaitOnce().map { it.string })
        release()
    }

    @Test fun invalidateAllDoesNotSettleForAnAnswerAlreadyOnItsWay() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(50.milliseconds)

        // A custom endpoint changes the row behind the cache's back.
        mock.data[row._id] = row.copy(int = 2)
        cache.invalidateAll()
        delay(5.seconds)

        assertEquals(listOf(2), list.awaitOnce().map { it.int })
        release()
    }

    @Test fun invalidatingARowDoesNotSettleForAnAnswerAlreadyOnItsWay() = runTest2 {
        val row = LargeTestModel(int = 1)
        val (mock, cache) = backgroundScope.fixture(row)
        val ref = cache.ref(row._id, RefreshPolicy.CACHED_IF_ANY)
        val release = ref.addListener { }
        delay(50.milliseconds)

        mock.data[row._id] = row.copy(int = 2)
        ref.invalidate()
        delay(5.seconds)

        assertEquals(2, ref.awaitOnce()?.int)
        release()
    }

    @Test fun aRowThatLeavesALiveListWhileItLoadsStaysOut() = runTest2 {
        val row = LargeTestModel(int = 1, boolean = true)
        val (mock, cache) = backgroundScope.fixture(row)
        val list = cache.query(Query(condition { it.boolean eq true }, byInt), RefreshPolicy.LIVE)
        val release = list.addListener { }
        while (cache.lastUpdate(row._id).state.getOrNull() == null) delay(10.milliseconds)
        delay(20.seconds)

        // Reopen on a new fetch, which reads the row just before it stops matching.
        cache.invalidateAll()
        delay(50.milliseconds)
        mock.change(CollectionUpdates(updates = setOf(row.copy(boolean = false))))
        delay(1.seconds)

        assertEquals(emptyList(), list.awaitOnce())
        release()
    }

    // Paging

    @Test fun invalidatingWhileAPageLoadsDoesNotFailThePage() = runTest2 {
        val rows = (1..6).map { LargeTestModel(int = it) }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val list = cache.query(Query(Condition.Always, byInt, limit = 2), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(1.seconds)

        val page = async { list.limit(4) }
        delay(50.milliseconds)
        cache.invalidateAll()
        page.await()
        delay(1.seconds)

        assertEquals(rows.take(4), list.awaitOnce())
        release()
    }

    @Test fun aPageThatFailedCanBeAskedForAgain() = runTest2 {
        val rows = (1..6).map { LargeTestModel(int = it) }
        val (mock, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val list = cache.query(Query(Condition.Always, byInt, limit = 2), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(1.seconds)

        mock.fails = true
        assertFails { list.limit(4) }
        mock.fails = false
        list.limit(4)

        assertEquals(rows.take(4), list.awaitOnce())
        release()
    }

    @Test fun aCaseInsensitiveListCanBePaged() = runTest2 {
        val rows = listOf("a", "B", "c", "D", "e").map { LargeTestModel(string = it) }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val byName = listOf(SortPart(LargeTestModel.string, ascending = true, ignoreCase = true))
        val list = cache.query(Query(Condition.Always, byName, limit = 2), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(1.seconds)

        list.limit(4)

        assertEquals(rows.take(4), list.awaitOnce())
        release()
    }

    @Test fun aListSortedByAFieldOfSomethingMissingCanBePaged() = runTest2 {
        val rows = listOf(null, null, "a", "b", "c").mapIndexed { index, value ->
            LargeTestModel(_id = Uuid.fromLongs(0, index.toLong()), embeddedNullable = value?.let { ClassUsedForEmbedding(it) })
        }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val byEmbedded = listOf(SortPart(LargeTestModel.embeddedNullable.notNull.value1))
        val list = cache.query(Query(Condition.Always, byEmbedded, limit = 2), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(1.seconds)

        list.limit(4)

        assertEquals(rows.take(4), list.awaitOnce())
        release()
    }

    @Test fun rowsWithNothingToSortByAreReachedByPaging() = runTest2 {
        val rows = listOf(3, 2, 1, null, null).mapIndexed { index, value ->
            LargeTestModel(_id = Uuid.fromLongs(0, index.toLong()), intNullable = value)
        }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        // As a sort typed into a URL or the admin is read: by the nullable field itself, not its notNull.
        val byIntNullable = listOf(SortPart(LargeTestModel.intNullable, ascending = false))
        val list = cache.query(Query(Condition.Always, byIntNullable, limit = 2), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(1.seconds)

        list.limit(4)
        assertEquals(rows.take(4), list.awaitOnce())
        list.limit(5)
        assertEquals(rows, list.awaitOnce())
        release()
    }

    @Test fun deletionsOneListNoticesDoNotBlankAnother() = runTest2 {
        val rows = (1..4).map { LargeTestModel(int = it) }
        val (mock, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val quiet = cache.query(Query(Condition.Always, byInt), RefreshPolicy.CACHED_IF_ANY)
        val quietRow = cache.ref(rows[1]._id, RefreshPolicy.CACHED_IF_ANY)
        val polling = cache.query(Query(condition { it.int lt 10 }, byInt), RefreshPolicy.poll(40.seconds))
        val releases = listOf(quiet.addListener { }, quietRow.addListener { }, polling.addListener { })
        delay(1.seconds)

        // Someone else deletes rows, which only the polling list finds out.
        for (deleted in 1..3) {
            mock.data.remove(rows[deleted]._id)
            delay(50.seconds)
            assertEquals(rows.take(1) + rows.drop(deleted + 1), quiet.state.getOrNull(), "after deleting $deleted")
            assertTrue(quietRow.state.ready, "the row should be known missing, not loading")
        }
        releases.forEach { it() }
    }

    @Test fun aShorterListRefreshingDoesNotShortenALongerOne() = runTest2 {
        val rows = (1..8).map { LargeTestModel(int = it) }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val long = cache.query(Query(Condition.Always, byInt, limit = 6), RefreshPolicy.CACHED_IF_ANY)
        val short = cache.query(Query(Condition.Always, byInt, limit = 2), RefreshPolicy.poll(40.seconds))
        val releases = listOf(long.addListener { }, short.addListener { })
        delay(1.seconds)

        repeat(100) {
            delay(1.seconds)
            assertEquals(rows.take(6), long.state.getOrNull())
        }
        releases.forEach { it() }
    }

    @Test fun aLongListStaysWholeAsRowsAreAddedBeforeIt() = runTest2 {
        val rows = (1..8).map { LargeTestModel(int = it) }
        val (_, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val long = cache.query(Query(Condition.Always, byInt, limit = 6), RefreshPolicy.CACHED_IF_ANY)
        val short = cache.query(Query(Condition.Always, byInt, limit = 2), RefreshPolicy.poll(40.seconds))
        val releases = listOf(long.addListener { }, short.addListener { })
        delay(50.seconds)

        val first = LargeTestModel(int = 0)
        cache.insert(first)
        repeat(60) {
            delay(1.seconds)
            assertEquals(listOf(first) + rows.take(5), long.state.getOrNull())
        }
        releases.forEach { it() }
    }

    @Test fun aShortPageArrivingAfterALongerOneDoesNotShortenTheList() = runTest2 {
        val rows = (1..12).map { LargeTestModel(int = it) }
        val (mock, cache) = backgroundScope.fixture(*rows.toTypedArray())
        val list = cache.query(Query(Condition.Always, byInt, limit = 3), RefreshPolicy.CACHED_IF_ANY)
        val release = list.addListener { }
        delay(1.seconds)

        mock.answerDelay = 300.milliseconds
        val short = async { list.limit(6) }
        delay(10.milliseconds)
        mock.answerDelay = 50.milliseconds
        list.limit(9)
        short.await()

        assertEquals(rows.take(9), list.state.getOrNull())
        release()
    }

    @Test fun constantInvalidationDoesNotKeepAListFromLoading() = runTest2 {
        val row = LargeTestModel()
        val (_, cache) = backgroundScope.fixture(row)
        backgroundScope.launch {
            while (true) {
                delay(50.milliseconds)
                cache.invalidateAll()
            }
        }
        val list = cache.query(Query(Condition.Always, byInt), RefreshPolicy.CACHED_IF_ANY)
        assertEquals(listOf(row), withTimeoutOrNull(5.seconds) { list.awaitOnce() })
    }

    @Test fun rowsInvalidatedTogetherAreReadTogether() = runTest2 {
        val rows = (1..5).map { LargeTestModel(int = it) }
        val (mock, cache) = backgroundScope.fixture(*rows.toTypedArray())
        rows.map { launch { cache.invalidate(it._id) } }.joinAll()
        assertEquals(1, mock.queries.size)
    }
}
