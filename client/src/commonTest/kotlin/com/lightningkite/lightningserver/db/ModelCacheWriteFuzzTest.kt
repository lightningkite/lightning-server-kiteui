package com.lightningkite.lightningserver.db

import com.lightningkite.kiteui.ConnectionException
import com.lightningkite.lightningserver.LsErrorException
import com.lightningkite.services.database.*
import com.lightningkite.services.database.optics.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * [ModelCache]'s writes in random orders, over a network that delays, reorders, fails and loses requests.
 *
 * Checks that the server got each row's writes in the order asked for, each once and saying only what its caller
 * changed, and that what is shown in the end is what the server holds.
 */
class ModelCacheWriteFuzzTest {
    private val row1 = LargeTestModel(_id = Uuid.fromLongs(0, 1), uuid = Uuid.NIL)
    private val rows = listOf(row1, row1.copy(_id = Uuid.fromLongs(0, 2)), row1.copy(_id = Uuid.fromLongs(0, 3)))

    /** What the server is asked to do with one row. */
    private sealed interface Request {
        data class Modify(val change: Modification<LargeTestModel>) : Request
        data class Put(val item: LargeTestModel) : Request
        /** Not a data object, as one delete must be told from another. */
        class Delete : Request {
            override fun toString() = "Delete"
        }
    }

    private class Server(private val network: Random, private val internet: CoroutineScope) :
        ClientModelRestEndpointsMock<LargeTestModel, Uuid>(internet, delayAmount = Duration.ZERO) {
        val arrived = HashMap<Uuid, ArrayList<Request>>()

        /** Rows whose last change the client was told failed, though it didn't. */
        val answerLost = HashSet<Uuid>()

        /** The client may not know what became of any row, as an answer about several was lost. */
        var otherAnswerLost = false

        /** The write that is out for each row. */
        val out = HashMap<Uuid, Request>()

        /** The write last answered for each row, and when. */
        val answered = HashMap<Uuid, Pair<Request, Instant>>()

        /** Off to let the first reads through. */
        var failures = false

        private fun wait() = network.nextInt(100).milliseconds

        /** Runs [action] when the request arrives. One cancelled on its way may arrive anyway. */
        private suspend fun <R> request(arrives: () -> Unit, answerLost: () -> Unit, action: suspend () -> R): R {
            val fate = if (failures) network.nextInt(10) else 9
            val travel = wait()
            val answer = CompletableDeferred<R>()
            val travelling = internet.launch {
                delay(travel)
                if (fate == 0) {
                    answer.completeExceptionally(ConnectionException("lost on the way there"))
                    return@launch
                }
                arrives()
                try {
                    answer.complete(action())
                } catch (e: LsErrorException) {
                    answer.completeExceptionally(e)
                }
            }
            try {
                val result = answer.await()
                delay(wait())
                if (fate == 1) {
                    answerLost()
                    throw ConnectionException("lost on the way back")
                }
                return result
            } finally {
                if (network.nextBoolean()) travelling.cancel()
            }
        }

        private suspend fun <R> write(id: Uuid, request: Request, action: suspend () -> R): R {
            assertNull(out.put(id, request), "two writes to one row were out together")
            try {
                return request({ arrived.getOrPut(id) { ArrayList() } += request }, { answerLost += id }, action)
                    .also { answerLost -= id }
            } finally {
                answered[id] = request to internet.now()
                out -= id
            }
        }

        private suspend fun <R> bulk(action: suspend () -> R): R = request({}, { otherAnswerLost = true }, action)

        override suspend fun query(input: Query<LargeTestModel>) = try {
            request({}, {}) { super.query(input) }
        } catch (e: ConnectionException) {
            otherAnswerLost = true
            throw e
        }
        override suspend fun modify(id: Uuid, input: Modification<LargeTestModel>) =
            write(id, Request.Modify(input)) { super.modify(id, input) }
        override suspend fun upsert(id: Uuid, input: LargeTestModel) = write(id, Request.Put(input)) { super.upsert(id, input) }
        override suspend fun replace(id: Uuid, input: LargeTestModel) = write(id, Request.Put(input)) { super.replace(id, input) }
        override suspend fun delete(id: Uuid) = write(id, Request.Delete()) { super.delete(id) }
        override suspend fun bulkModify(input: MassModification<LargeTestModel>) = bulk { super.bulkModify(input) }
        override suspend fun insertBulk(input: List<LargeTestModel>) = bulk { super.insertBulk(input) }
        override suspend fun bulkDelete(input: Condition<LargeTestModel>) = bulk { super.bulkDelete(input) }
    }

    private class Write(
        val name: String,
        /** What this sets through a reference, a field or the whole "row". It is sent even when its page closes. */
        val sets: String?,
        val isRequest: (Request) -> Boolean,
    ) {
        lateinit var job: Job

        /** What was out for the row when this was cancelled. */
        var outWhenCancelled: Request? = null

        /** Cancelled while it waited its turn. */
        var dropped = false
        var connectionFailed = false
        override fun toString() = name + (if (dropped) " (dropped)" else "") + (if (connectionFailed) " (failed)" else "")
    }

    /** Whether [requests] are [writes] in order, leaving out only those that may be. */
    private fun explains(writes: List<Write>, requests: List<Request>, failures: Boolean): Boolean {
        // reachable[n]: the first n requests are explained by the writes so far.
        var reachable = BooleanArray(requests.size + 1) { it == 0 }
        writes.forEachIndexed { index, write ->
            val mayBeMissing = if (write.dropped)
                // Nobody is told how a dropped one went, so it may also have failed.
                write.sets == null || failures || writes.drop(index + 1).any { it.sets == write.sets || it.sets == "row" }
            else write.connectionFailed || (failures && write.job.isCancelled)
            // Deletes look the same, so which of them was out when one was cancelled isn't certain.
            val cancelledDelete = write.job.isCancelled && write.isRequest(Request.Delete())
            val mayArrive = write.sets != null || !write.dropped || cancelledDelete
            reachable = BooleanArray(requests.size + 1) { n ->
                (reachable[n] && (mayBeMissing || (cancelledDelete && write.sets == null))) || (n > 0 && mayArrive && reachable[n - 1] && write.isRequest(requests[n - 1]))
            }
        }
        return reachable[requests.size]
    }

    private suspend fun CoroutineScope.run(seed: Int, failures: Boolean = false, bulk: Boolean = false) {
        val random = Random(seed)
        val app = this + SupervisorJob(coroutineContext[Job])
        val server = Server(Random(seed + 1_000_000), app)
        server.data.putAll(rows.associateBy { it._id })
        val cache = ModelCache(server, LargeTestModel.serializer(), scope = app)
        val refs = rows.associate { it._id to cache.ref(it._id, RefreshPolicy.CACHED_IF_ANY) }
        val list = cache.query(Query(orderBy = sort { it.int.ascending() }), RefreshPolicy.CACHED_IF_ANY)
        list.addListener { }
        refs.values.forEach { it.addListener { } }
        delay(1.seconds)
        server.failures = failures

        val writes = rows.associate { it._id to ArrayList<Write>() }
        val bulkWrites = ArrayList<Job>()
        val history = ArrayList<String>()
        fun newPage() = app + SupervisorJob(app.coroutineContext[Job])
        var page = newPage()

        fun cancel(id: Uuid, write: Write) {
            if (write.job.isCompleted || write.job.isCancelled) return
            // Two deletes look the same, and only the first can be out.
            fun isOut(it: Write) = server.out[id]?.let { out ->
                it.isRequest(out) && (!it.job.isCompleted || it.outWhenCancelled === out)
            } == true
            // The caller hears of the answer a little after the next write goes out.
            val justAnswered = server.answered[id]?.let { (request, at) -> at == app.now() && write.isRequest(request) } == true
            write.dropped = !justAnswered && writes.getValue(id).firstOrNull(::isOut) != write
            write.outWhenCancelled = server.out[id]
            write.job.cancel()
        }

        repeat(40) { n ->
            val id = rows.random(random)._id
            val ref = refs.getValue(id)
            val ofRow = writes.getValue(id)

            fun write(name: String, sets: String? = null, isRequest: (Request) -> Boolean, action: suspend () -> Unit) {
                val write = Write("$name $n", sets, isRequest)
                ofRow += write
                history += "row ${rows.indexOfFirst { it._id == id }}: $name $n"
                write.job = page.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        action()
                    } catch (_: ConnectionException) {
                        write.connectionFailed = true
                    } catch (_: LsErrorException) {
                        // The row was deleted.
                    }
                }
            }

            fun set(field: String, change: (LargeTestModel) -> LargeTestModel) {
                // A row that is loading takes its turn only once it has loaded.
                val held = ref.state.getOrNull() ?: return
                val value = change(held)
                val beingDeleted = cache.expected(id, held) == null
                val request =
                    if (beingDeleted) Request.Put(value) else Request.Modify(com.lightningkite.lightningdb.modification(held, value)!!)
                write("set $field", sets = if (beingDeleted) "row" else field, isRequest = { it == request }) { ref.set(value) }
            }

            when (random.nextInt(if (bulk) 16 else 13)) {
                0, 1 -> set("string") { it.copy(string = "s$n") }
                2, 3 -> set("int") { it.copy(int = n + 1) }
                4 -> {
                    // As a bound control writes: each value cancels the one before.
                    ofRow.lastOrNull { it.sets == "string" }?.let { cancel(id, it) }
                    set("string") { it.copy(string = "bound $n") }
                }
                5, 6 -> {
                    val change = modification<LargeTestModel> { it.list += n }
                    write("modify", isRequest = { it == Request.Modify(change) }) { cache.modify(id, change) }
                }
                7 -> {
                    val item = row1.copy(_id = id, string = "replaced $n")
                    write("replace", isRequest = { it == Request.Put(item) }) { cache.replace(id, item) }
                }
                8 -> {
                    val item = row1.copy(_id = id, string = "upserted $n")
                    write("upsert", isRequest = { it == Request.Put(item) }) { cache.upsert(id, item) }
                }
                9 -> write("delete", isRequest = { it is Request.Delete }) { cache.delete(id) }
                10 -> ofRow.filter { !it.job.isCompleted }.randomOrNull(random)?.let {
                    history += "cancel $it"
                    cancel(id, it)
                }
                11 -> {
                    history += "close the page"
                    // Latest first, so that each still sees whether earlier ones are out.
                    writes.forEach { (id, ofRow) -> ofRow.reversed().forEach { cancel(id, it) } }
                    page.cancel()
                    page = newPage()
                }
                12 -> write("set to null", sets = "row", isRequest = { it is Request.Delete }) { ref.set(null) }
                else -> bulkWrites += page.launch(start = CoroutineStart.UNDISPATCHED) {
                    val change = modification<LargeTestModel> { it.list += n }
                    try {
                        when (random.nextInt(4)) {
                            0 -> {
                                history += "bulk modify $n"
                                cache.bulkModify(MassModification(Condition.Always, change))
                            }
                            1 -> {
                                history += "bulk modify by ID $n"
                                cache.bulkModify(setOf(id), change)
                            }
                            2 -> {
                                history += "bulk delete $n"
                                cache.bulkDelete(condition { it._id eq id })
                            }
                            3 -> {
                                history += "bulk insert $n"
                                cache.bulkInsert(listOf(row1.copy(_id = id, string = "inserted $n")))
                            }
                        }
                    } catch (_: ConnectionException) {
                    }
                }
            }
            if (random.nextInt(3) > 0) delay(random.nextInt(80).milliseconds)
        }
        delay(30.seconds)

        val story = "Seed $seed:\n" + history.joinToString("\n")
        assertTrue(bulkWrites.all { it.isCompleted }, story)
        writes.forEach { (id, ofRow) ->
            assertEquals(emptyList(), ofRow.filter { !it.job.isCompleted }, "Left waiting.\n$story")
            assertSame(row1, cache.expected(id, row1), "Left in line.\n$story")
            val requests = server.arrived[id].orEmpty()
            assertTrue(
                explains(ofRow, requests, failures),
                "Asked for:\n${ofRow.joinToString("\n")}\nArrived:\n${requests.joinToString("\n")}\n$story",
            )
            val held = server.data[id]
            val shown = refs.getValue(id).state.getOrNull()
            if (id !in server.answerLost && !server.otherAnswerLost)
                assertEquals(held, shown, "The row shown, less the one held: ${com.lightningkite.lightningdb.modification(held, shown)}\n$story")
        }
        if (server.answerLost.isEmpty() && !server.otherAnswerLost)
            assertEquals(server.data.values.sortedWith(compareBy({ it.int }, { it._id })), list.state.getOrNull(), "The list shown.\n$story")
        app.cancel()
    }

    @Test fun writes() = runTest2 { repeat(1000) { backgroundScope.run(it) } }

    @Test fun writesThatMayFail() = runTest2 { repeat(1000) { backgroundScope.run(it, failures = true) } }

    @Test fun writesAndBulkWrites() = runTest2 { repeat(1000) { backgroundScope.run(it, bulk = true) } }

    @Test fun writesAndBulkWritesThatMayFail() = runTest2 { repeat(1000) { backgroundScope.run(it, failures = true, bulk = true) } }
}
