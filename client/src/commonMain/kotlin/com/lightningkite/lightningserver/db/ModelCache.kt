package com.lightningkite.lightningserver.db

import com.lightningkite.kiteui.Log
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.lightningserver.networking.toTypedWebSocket
import com.lightningkite.lightningserver.typed.ClientModelRestEndpoints
import com.lightningkite.lightningserver.typed.ClientModelRestUpdatesWebSocket
import com.lightningkite.services.database.*
import com.lightningkite.services.database.optics.AnyOptic
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.NotNullOptic
import com.lightningkite.services.database.optics.Optic
import com.lightningkite.reactive.context.onRemove
import com.lightningkite.reactive.core.*
import com.lightningkite.reactive.extensions.plus
import com.lightningkite.reactive.extensions.use
import com.lightningkite.reactive.lensing.lens
import com.lightningkite.reactive.lensing.lensListenable
import kotlinx.coroutines.*
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

public class ModelCache<T : HasId<ID>, ID : Comparable<ID>>(
    public val uncached: ClientModelRestEndpoints<T, ID>,
    override val serializer: KSerializer<T>,
    websocket: ClientModelRestUpdatesWebSocket<T, ID>? = @Suppress("UNCHECKED_CAST") (uncached as? ClientModelRestUpdatesWebSocket<T, ID>),
    override val defaultRefreshPolicy: RefreshPolicy = RefreshPolicy.maxAge(5.minutes),
    private val scope: CoroutineScope = AppScope,
    private val log: Log? = null,
    versionOf: ((T) -> Long?)? = null,
    // Claude: Decodes the group keys the server JSON-encodes, so it should match the fetcher's Json.
    private val json: Json = DefaultJson,
) : ModelStore<T, ID> {
    internal val coverage: CoverageIndex<T, ID> = CoverageIndex(serializer, versionOf)
    private val pollWaits: InterruptibleDelay = InterruptibleDelay()

    override fun toString(): String = "ModelCache(${serializer.descriptor.serialName})"

    private val sockets: SharedCollectionUpdatesSocket<T, ID>? = websocket?.let {
        SharedCollectionUpdatesSocket(
            scope = scope,
            socket = it.updates().toTypedWebSocket(),
            log = log?.tag("Sockets"),
            onChange = { update ->
                if (update.overload) {
                    invalidateAll()
                } else {
                    inFlight.forEach { request ->
                        request.left += update.remove
                        update.updates.associateByTo(request.heard) { it._id }
                    }
                    coverage.socketDelta(
                        changed = update.updates,
                        removed = update.remove,
                        at = scope.now(),
                        live = { condition, since -> queryIsLive(condition, since) },
                    )
                    // Claude: A list that lost a row is now short of the limit its reader asked for.
                    if (update.remove.isNotEmpty()) pollWaits.interrupt()
                }
            }
        )
    }

    private val freshnessChanges: Listenable = sockets?.let { coverage.updates + it.listeningStatus } ?: coverage.updates

    init {
        scope.launch {
            try {
                coverage.useMasking(uncached.permissions().readMask)
                // Claude: A non-empty mask can empty out what readers hold mid-poll, so wake them.
                pollWaits.interrupt()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log?.log("Could not read permissions, so masked sorts stay conservative: $e")
            }
        }
    }

    @Deprecated("Renamed to uncached", ReplaceWith("uncached"))
    public val skipCache: ClientModelRestEndpoints<T, ID> get() = uncached

    // =============================================================================
    // Reads
    // =============================================================================

    override fun detail(id: ID, refresh: RefreshPolicy): Reactive<T?> =
        ItemReader(id, refresh)

    override fun query(query: Query<T>, refresh: RefreshPolicy): LimitReactiveList<T> {
        // A skipped query says nothing about the rows before it, so "everything from the start of
        // the order through here" - the only claim this cache knows how to make - is unavailable.
        require(query.skip == 0) { "ModelCache cannot cache a query with skip; page with limit() instead." }
        require(query.limit > 0) { "ModelCache needs a positive limit; a limit of ${query.limit} asks the server for nothing." }
        return ListReader(totallyOrdered(query), refresh)
    }

    override fun count(condition: Condition<T>, refresh: RefreshPolicy): Reactive<Int> =
        SummaryReader(
            key = CountKey(condition),
            condition = condition,
            fields = emptyList(),
            refreshPolicy = refresh,
            local = {
                // Claude: The server narrows a count by the read mask, which rows held can't reproduce.
                coverage.takeIf { it.unmasked }
                    ?.known(Query(condition, idOrder, limit = Int.MAX_VALUE))
                    ?.takeIf { !it.partial }
                    ?.let { WithTimestamp(it.items.size, it.at) }
            },
            request = { uncached.count(condition) },
        )

    override fun <K> groupCount(condition: Condition<T>, groupBy: Optic<T, K>, refresh: RefreshPolicy): Reactive<Map<K, Int>> {
        val query = GroupCountQuery(condition, groupBy)
        return SummaryReader(
            key = query,
            condition = condition,
            fields = listOf(groupBy),
            refreshPolicy = refresh,
            // Claude: The "2" endpoints JSON-encode their keys; the others use toString, which can't be decoded.
            request = { uncached.groupCount2(query).mapKeys { json.decodeFromString(groupBy.serializer, it.key) } },
        )
    }

    override fun aggregate(query: AggregateQuery<T>, refresh: RefreshPolicy): Reactive<Double?> =
        SummaryReader(
            key = query,
            condition = query.condition,
            fields = listOf(query.property),
            refreshPolicy = refresh,
            request = { uncached.aggregate(query) },
        )

    override fun <K> groupAggregate(
        aggregate: Aggregate,
        condition: Condition<T>,
        groupBy: Optic<T, K>,
        property: Optic<T, out Number?>,
        refresh: RefreshPolicy,
    ): Reactive<Map<K, Double?>> {
        val query = GroupAggregateQuery(aggregate, condition, groupBy, property)
        return SummaryReader(
            key = query,
            condition = condition,
            fields = listOf(groupBy, property),
            refreshPolicy = refresh,
            request = { uncached.groupAggregate2(query).mapKeys { json.decodeFromString(groupBy.serializer, it.key) } },
        )
    }

    override fun lastUpdate(id: ID): Reactive<ModelStore.LastUpdate?> {
        val query = coverage.idQuery(id)
        return freshnessChanges.lensListenable {
            coverage.known(query)?.let { ModelStore.LastUpdate(it.at, live = itemIsLive(it.items.firstOrNull(), it.at)) }
        }
    }

    override fun lastUpdate(query: Query<T>): Reactive<ModelStore.LastUpdate?> {
        val query = totallyOrdered(query)
        return freshnessChanges.lensListenable {
            coverage.known(query)?.let { ModelStore.LastUpdate(it.at, live = queryIsLive(query.condition, it.at)) }
        }
    }

    // =============================================================================
    // Writes - all recorded in the coverage index as changes we watched happen
    // =============================================================================

    override suspend fun insert(item: T): T =
        inTurn(item._id, { item }, row = { it }) { uncached.insert(item) }

    override suspend fun bulkInsert(items: List<T>): List<T> = finishing {
        val request = InFlight<T, ID>()
        val inserted = request.during { uncached.insertBulk(items) }
        val ids = inserted.mapTo(HashSet()) { it._id }
        inFlight.forEach { it.written += ids }
        coverage.mutated(inserted, scope.now())
        reread(inserted.filter { request.mayBeNewerThan(it._id, it) }.mapTo(HashSet()) { it._id })
        inserted
    }

    override suspend fun upsert(id: ID, item: T): T =
        inTurn(id, { item }, row = { it }) { uncached.upsert(id, item) }

    override suspend fun replace(id: ID, item: T): T =
        inTurn(id, { item }, row = { it }) { uncached.replace(id, item) }

    override suspend fun modify(id: ID, modification: Modification<T>): T =
        inTurn(id, { it?.let(modification::invoke) }, row = { it }) { uncached.modify(id, modification) }

    /** Like [modify], for a [setting] that only assigns: it is sent even if the caller is cancelled while it waits its turn. */
    internal suspend fun assign(id: ID, setting: Modification<T>): T =
        inTurn(id, { it?.let(setting::invoke) }, setting.affectsPaths(), { it }) { uncached.modify(id, setting) }

    /** Makes the row [item], or deletes it for `null`. It is sent like [assign]. */
    internal suspend fun assignRow(id: ID, item: T?) {
        val wholeRow = listOf(emptyList<Field<*, *>>())
        if (item == null) inTurn(id, { null }, wholeRow, { null }) { uncached.delete(id) }
        else inTurn(id, { item }, wholeRow, { it }) { uncached.upsert(id, item) }
    }

    override suspend fun delete(id: ID): Unit =
        inTurn(id, { null }, row = { null }) { uncached.delete(id) }

    /**
     * Runs [write] to its end though its caller is cancelled, which calls [onLeave]: stopping it wouldn't tell whether
     * the server got it.
     */
    private suspend fun <R> finishing(onLeave: () -> Unit = {}, write: suspend () -> R): R {
        val answer = CompletableDeferred<R>()
        var left = false
        // Not NonCancellable: a closed page would keep running until the answer came.
        // The rest of the caller's context still applies to the request, such as suppressConnectivityIssues.
        val callerContext = currentCoroutineContext().minusKey(Job).minusKey(ContinuationInterceptor)
        scope.launch(callerContext, start = CoroutineStart.UNDISPATCHED) {
            try {
                answer.complete(write())
            } catch (e: Throwable) {
                answer.completeExceptionally(e)
                if (left && e !is CancellationException) log?.log("A write failed after its caller had left: $e")
            }
        }
        try {
            return answer.await()
        } catch (e: CancellationException) {
            left = true
            onLeave()
            throw e
        }
    }

    /** A write that changes its row by [change]. [assigns] is the paths an [assign] or [assignRow] sets. */
    private class Write<T>(val previous: Job?, val change: (T?) -> T?, val assigns: List<List<Field<*, *>>>?) {
        val finished: CompletableJob = Job()
    }

    /** Each row's unanswered writes in the order asked for. */
    private val writes = HashMap<ID, ArrayList<Write<T>>>()

    /** Returns [held], the row [id], as its unanswered writes will leave it. */
    internal fun expected(id: ID, held: T?): T? = writes[id].orEmpty().fold(held) { row, write -> write.change(row) }

    /**
     * Runs [send] once every earlier write to the row [id] has finished, then records its answer. [row] is the row an answer
     * holds, or `null` once deleted.
     *
     * Requests sent together can reach the server, and be answered, in any order, so an older edit could
     * otherwise replace a newer one.
     */
    private suspend fun <R> inTurn(
        id: ID,
        change: (T?) -> T?,
        assigns: List<List<Field<*, *>>>? = null,
        row: (R) -> T?,
        send: suspend () -> R,
    ): R {
        val queue = writes.getOrPut(id) { ArrayList() }
        val write = Write(queue.lastOrNull()?.finished, change, assigns)
        queue += write

        val caller = currentCoroutineContext()
        var sent = false
        return finishing(onLeave = { if (assigns == null && !sent) queue.remove(write) }) {
            try {
                write.previous?.join()
                // The page closed, or a bound control has a newer value.
                val unwanted = !caller.isActive && (assigns == null || queue.drop(queue.indexOf(write) + 1).any { later ->
                    assigns.all { path -> later.assigns.orEmpty().any { path.take(it.size) == it } }
                })
                if (unwanted) {
                    queue.remove(write)
                    throw CancellationException("No longer wanted")
                }
                sent = true
                val request = InFlight<T, ID>()
                val answer = try {
                    request.during(send)
                } finally {
                    queue.remove(write)
                }
                inFlight.forEach { it.written += id }
                val written = row(answer)
                if (written == null) deletionRecorded(setOf(id)) else coverage.mutated(listOf(written), scope.now())
                if (request.mayBeNewerThan(id, written)) scope.launch { reread(setOf(id)) }
                answer
            } finally {
                // A dropped write gets here late, when later ones may already have a new list.
                if (queue.isEmpty() && writes[id] === queue) writes.remove(id)
                write.finished.complete()
            }
        }
    }

    override suspend fun bulkModify(bulkUpdate: MassModification<T>): Int = finishing {
        fun matching() = coverage.cachedItems().filter { bulkUpdate.condition(it) }.mapTo(HashSet()) { it._id }
        // Claude: Read before the change; afterwards the modified rows may no longer match.
        val held = matching()
        val count = uncached.bulkModify(bulkUpdate)
        held += matching() // Rows learned of meanwhile
        doubtAnswersOnTheirWay()
        coverage.bulkModified(bulkUpdate.modification, scope.now())
        reread(held)
        count
    }

    override suspend fun bulkModify(ids: Set<ID>, modification: Modification<T>): Int = finishing {
        val count = uncached.bulkModify(MassModification(Condition.OnField(idProp, Condition.Inside(ids)), modification))
        inFlight.forEach { it.written += ids }
        coverage.rowsModified(modification, scope.now())
        reread(ids)
        count
    }

    override suspend fun bulkDelete(condition: Condition<T>): Int = finishing {
        val request = InFlight<T, ID>()
        val count = request.during { uncached.bulkDelete(condition) }
        localBulkDelete(condition)
        // The server may have got some of these only after it deleted.
        reread(request.written + request.heard.filterValues { condition(it) }.keys)
        count
    }

    // Claude: Fetches rather than only forgetting, because a list that covers this ID would otherwise keep answering for it.
    override suspend fun invalidate(id: ID) {
        coverage.invalidate(id)
        multigetAgain(Again(id))
        pollWaits.interrupt()
    }

    override fun invalidateAll() {
        doubtAnswersOnTheirWay()
        coverage.invalidate(scope.now())
        pollWaits.interrupt()
    }

    /** Reads [ids] again after a write to them. The write succeeded, so failing to is only logged. */
    private suspend fun reread(ids: Set<ID>) {
        try {
            if (ids.isNotEmpty()) fetchByIds(ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log?.log("Could not read $ids again after writing to them: $e")
        }
        // Claude: Waking the readers lets a list that lost a row fetch the one that moved up to fill the gap.
        pollWaits.interrupt()
    }

    private var staleRowWake: Job? = null
    private var staleRowWokeAt: Instant = Instant.DISTANT_PAST

    // A stale row costs other open lists their claims, and one that never polls would stay loading. Spaced out,
    // since two lists the server filters in ways we can't see could each find the other's rows stale, forever.
    // Until the read mask is known, that is likely enough to always wait.
    private fun wakeAfterStaleRow() {
        if (staleRowWake?.isActive == true) return
        staleRowWake = scope.launch {
            delay(if (coverage.maskKnown) 5.seconds - (scope.now() - staleRowWokeAt) else 5.seconds)
            staleRowWokeAt = scope.now()
            pollWaits.interrupt()
        }
    }

    private fun deletionRecorded(ids: Set<ID>) {
        coverage.deleted(ids, scope.now())
        pollWaits.interrupt()
    }

    // =============================================================================
    // Local updates - change the cache without calling the server
    // =============================================================================

    override fun localUpsert(item: T) {
        coverage.mutated(listOf(item), scope.now())
    }

    override fun localDelete(id: ID) {
        deletionRecorded(setOf(id))
    }

    override fun localBulkModify(bulkUpdate: MassModification<T>) {
        doubtAnswersOnTheirWay()
        val updated = coverage.cachedItems().filter { bulkUpdate.condition(it) }.map { bulkUpdate.modification(it) }
        coverage.bulkModified(bulkUpdate.modification, scope.now())
        coverage.mutated(updated, scope.now())
        pollWaits.interrupt()
    }

    override fun localBulkDelete(condition: Condition<T>) {
        doubtAnswersOnTheirWay()
        coverage.bulkDeleted(condition, scope.now())
        pollWaits.interrupt()
    }

    @Deprecated("Use localBulkModify or localBulkDelete instead")
    public fun localSignalUpdate(matching: (T) -> Boolean, modify: (T) -> T?) {
        val updates = HashSet<T>()
        val removals = HashSet<ID>()
        coverage.cachedItems().filter(matching).forEach {
            modify(it)?.let { updated -> updates.add(updated) } ?: removals.add(it._id)
        }
        if (updates.isNotEmpty()) coverage.mutated(updates, scope.now())
        if (removals.isNotEmpty()) deletionRecorded(removals)
    }

    // =============================================================================
    // Fetching
    // =============================================================================

    private val idProp = serializer._id()

    private val idOrder: List<SortPart<T>> = listOf<SortPart<T>>().ensureTotal(serializer)

    // Claude: Keeps a count's key from equalling some other summary keyed by a bare condition.
    private data class CountKey<T>(val condition: Condition<T>)

    private val multiget: BatchAndQueue<ID, T?> = BatchAndQueue<ID, T?>(scope, log = log?.tag("multiget")) { ids ->
        val map = fetchByIds(ids.toSet()).associateBy { it._id }
        ids.map { map[it] }
    }

    /** Not a data class: each is a new input, so none shares a request that may have gone out before the change. */
    private class Again<ID>(val id: ID)

    private val multigetAgain: BatchAndQueue<Again<ID>, Unit> = BatchAndQueue(scope, log = log?.tag("multigetAgain")) { rows ->
        fetchByIds(rows.mapTo(HashSet()) { it.id })
        rows.map { }
    }

    private suspend fun fetchByIds(ids: Set<ID>): List<T> = ask(
        Query(
            condition = Condition.OnField(idProp, Condition.Inside(ids)),
            // Must cover the whole batch.  Anything the query doesn't return is treated as
            // confirmed-missing below, so a limit shorter than the batch would report existing
            // items as deleted.  Query's default limit is far smaller than a full batch.
            limit = ids.size,
        )
    ) { found, at -> coverage.identified(found, ids - found.mapTo(HashSet()) { it._id }, at) }

    /** What has been learned while a request was out, which its answer may not know. */
    private class InFlight<T, ID> {
        var invalidated = false

        /** The rows the socket said left its subscriptions, which it doesn't send the new version of. */
        val left = HashSet<ID>()

        /** The rows the socket sent, in their latest version. */
        val heard = HashMap<ID, T>()

        /** The rows for which a write was answered. */
        val written = HashSet<ID>()

        /** Whether what was learned about the row [id] may be newer than [answer], or than its deletion for `null`. */
        fun mayBeNewerThan(id: ID, answer: T?): Boolean {
            val heardOtherwise = if (answer == null) id in heard else id in left || heard[id].let { it != null && it != answer }
            return invalidated || id in written || heardOtherwise
        }
    }

    private val inFlight = HashSet<InFlight<T, ID>>()

    private suspend fun <R> InFlight<T, ID>.during(request: suspend () -> R): R {
        inFlight += this
        try {
            return request()
        } finally {
            inFlight -= this
        }
    }

    /** Has every request that is out asked again, since rows not held may have changed after the server read them. */
    private fun doubtAnswersOnTheirWay() {
        inFlight.forEach { it.invalidated = true }
    }

    /**
     * Sends [query] and has [record] store the answer, asking again if what was held was invalidated meanwhile.
     *
     * Only once, or invalidations coming faster than answers would keep anything from ever loading.
     */
    private suspend fun ask(query: Query<T>, record: (rows: List<T>, at: Instant) -> Unit): List<T> {
        var askedAgain = false
        while (true) {
            val request = InFlight<T, ID>()
            inFlight += request
            try {
                // Stamped before the request goes out, not after it returns, so a fetch that
                // raced a change is never authoritative for longer than it was in flight.
                val at = scope.now()
                val rows = uncached.query(query)
                while (askedAgain || !request.invalidated) {
                    val left = rows.map { it._id }.filterTo(HashSet()) { it in request.left }
                    if (left.isEmpty()) {
                        record(rows, at)
                        return rows
                    }
                    request.left.clear()
                    fetchByIds(left)
                }
                askedAgain = true
            } finally {
                inFlight -= request
            }
        }
    }

    // Each query carries its own outcome, since a batch that throws fails every caller in it.
    private val queryInternal: BatchAndQueue<Query<T>, Result<List<T>>> =
        BatchAndQueue<Query<T>, Result<List<T>>>(scope, log = log?.tag("queryInternal")) { queries ->
            coroutineScope {
                queries.map { query ->
                    async {
                        try {
                            Result.success(ask(query) { rows, at -> if (coverage.queried(query, rows, at)) wakeAfterStaleRow() })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }.awaitAll()
            }
        }

    // Make the sort total before it ever reaches the server.  The cache already materializes
    // lists with `ensureTotal` applied, so without this the server and the client can disagree
    // about which tied rows fall inside the limit; it is also what makes a pagination cursor
    // (`orderBy.after`) well defined.  Note this changes the ORDER BY sent to the server.
    private fun totallyOrdered(query: Query<T>): Query<T> = query.copy(orderBy = query.orderBy.ensureTotal(serializer))

    // =============================================================================
    // Liveness
    // =============================================================================

    private fun socketCoveredSince(timestamp: Instant, matches: (Condition<T>) -> Boolean): Boolean =
        sockets?.listeningStatus?.value?.requirements
            ?.asSequence()
            ?.filter { matches(it.condition) }
            ?.minOfOrNull { it.coveredSince ?: Instant.DISTANT_FUTURE }
            ?.let { timestamp > it } == true

    private fun itemIsLive(item: T?, at: Instant): Boolean =
        item != null && socketCoveredSince(at) { it(item) }

    private fun queryIsLive(condition: Condition<T>, at: Instant): Boolean =
        socketCoveredSince(at) { it == condition }

    // =============================================================================
    // Readers
    // =============================================================================

    private abstract inner class SelfRefreshing<V>(
        protected val refreshPolicy: RefreshPolicy,
    ) : Reactive<V> {
        protected abstract val socketCondition: Condition<T>

        protected abstract fun cached(): WithTimestamp<V>?

        protected abstract fun isLive(cached: WithTimestamp<V>): Boolean

        protected open fun needsMore(): Boolean = false

        // Claude: Lists can need more forever when the server matches differently than we do, so only
        // readers whose need always ends with a fetch may chase it.
        protected open val chasesChanges: Boolean = false

        protected abstract suspend fun retrieve()

        protected abstract val log: Log?

        protected val changes: Listenable get() = coverage.updates

        protected val pollWait: InterruptibleDelay = this@ModelCache.pollWaits.child()

        private val fetchError: Signal<Exception?> = Signal(null)

        private var enteredAt: Instant = Instant.DISTANT_PAST

        private fun WithTimestamp<V>.acceptableOnArrival(): Boolean =
            isLive(this) || enteredAt - at < refreshPolicy.maximumAge

        private fun WithTimestamp<V>.freshWithin(window: Duration): Boolean =
            isLive(this) || scope.now() - at < window

        protected suspend fun fetch(): Unit = recordingOutcome { retrieve() }

        protected suspend fun <R> recordingOutcome(action: suspend () -> R): R {
            try {
                return action().also { fetchError.value = null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fetchError.value = e
                throw e
            }
        }

        private suspend fun fetchInBackground() {
            try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log?.log("Fetch failed: $e")
            }
        }

        private val refreshing: ResourceUse = ResourceUse(scope) {
            onRemove { log?.log("No longer needed") }

            // Sockets are preferred whenever we would otherwise poll often, since frequent polling
            // is wasteful when the server can just tell us.
            val socket = if (refreshPolicy.pullFrequency < 30.seconds && sockets != null) {
                log?.log("Using socket")
                sockets.require(socketCondition).also { r ->
                    use(r)
                    // Anything that changed while we were disconnected was missed, so refetch.
                    onRemove(r.satisfied.addListener {
                        if (r.satisfied.value) launch {
                            log?.log("Fetching after socket connected")
                            fetchInBackground()
                        }
                    })
                }
            } else null

            if (chasesChanges) onRemove(changes.addListener { if (needsMore()) pollWait.interrupt() })

            val acceptable = cached()?.let { it.freshWithin(refreshPolicy.maximumAge) && !needsMore() } == true
            if (acceptable) log?.log("Found existing value")
            else {
                if (socket != null) {
                    // Give the socket a moment to connect first, or we fetch and then immediately
                    // refetch when it connects milliseconds later.
                    log?.log("Waiting for socket to connect...")
                    withTimeoutOrNull<Unit>(5.seconds) { socket.wait() } ?: log?.log("Socket did not connect")
                }
                log?.log("Initial fetch")
                fetchInBackground()
            }

            // Never go back to the server more often than this, no matter what was asked for.
            val floor = 5.seconds

            // How often this screen refreshes itself, or null when the caller asked for no polling.
            //
            // [RefreshPolicy.maximumAge] deliberately plays no part here.  It is an entry condition, answered once
            // by [acceptable] above: arriving somewhere new is when it matters whether what we
            // inherited is fresh enough to show, because a screen that opens on stale data betrays
            // what people expect a page transition to do.  Staying on that screen is a different
            // question, and letting a tolerance for slightly stale data double as a polling rate is
            // how "I'll accept data ten seconds old" turns into hitting the server every ten seconds.
            // Zero asks for live data, which without a covering socket means polling at the floor.
            val cadence: Duration? = refreshPolicy.pullFrequency.takeIf { it.isFinite() }?.coerceAtLeast(floor)

            while (true) {
                val held = cached()
                val wait = when {
                    // Nothing held, or knowledge that runs out before the limit does.
                    held == null || needsMore() -> Duration.ZERO
                    // A socket is promising to tell us about changes, so there is nothing to poll for.
                    isLive(held) -> null
                    // Measured from when the row was last known rather than from when this reader
                    // arrived, so opening a screen beside data fetched a moment ago waits out the
                    // remainder of the interval instead of starting a fresh one.
                    else -> cadence?.minus(scope.now() - held.at)
                }
                when {
                    wait == null -> {
                        // Nothing to refresh for.  Wake anyway on the same cadence: a socket going
                        // down does not interrupt us, and noticing it late is how a reader ends up
                        // trusting a promise nobody is keeping any more.  Waking is not fetching.
                        log?.log("Nothing to refresh for")
                        pollWait.delay(floor)
                    }

                    wait > Duration.ZERO -> {
                        log?.log("No need to pull for $wait")
                        pollWait.delay(wait)
                    }

                    else -> {
                        log?.log("Needs pull, starting")
                        fetchInBackground()
                        // Wait a full interval before retrying, so failures don't spin.
                        // Claude: With no pull frequency, only a failure retries on the clock. A list the
                        // server can never complete waits for a change instead.
                        val pause = cadence ?: if (fetchError.value != null) floor else Duration.INFINITE
                        // Claude: A reader that chases changes can't be woken early here, or a stream of
                        // changes or failures would refetch on every one. After a success it rechecks at
                        // the floor, which also catches a change that landed mid-fetch.
                        if (chasesChanges) delay(if (fetchError.value == null) floor else pause)
                        else pollWait.delay(pause)
                    }
                }
            }
        }

        private val processWhileRunning: ResourceUse = object : ResourceUse {
            override fun beginUse(): () -> Unit {
                enteredAt = scope.now()
                return refreshing.beginUse()
            }
        }

        override val state: ReactiveState<V>
            get() {
                val held = cached()
                if (held != null && held.acceptableOnArrival()) {
                    // A refresh that is failing only becomes the answer once what we hold has aged
                    // past what the caller was willing to open on.  Before that the data is the
                    // better answer; after it, saying nothing about a server we cannot reach would
                    // leave someone reading minutes-old rows with no sign anything is wrong.
                    fetchError.value
                        ?.takeIf { !held.freshWithin(refreshPolicy.maximumAge) }
                        ?.let { return ReactiveState.exception(it) }
                    return ReactiveState(held.item)
                }
                return fetchError.value?.let { ReactiveState.exception(it) } ?: ReactiveState.notReady
            }

        private val observed: Reactive<V> by lazy {
            object : Reactive<V> {
                override val state: ReactiveState<V> get() = this@SelfRefreshing.state
                override fun addListener(listener: () -> Unit): Release = changes.addListener(listener)
            }.lens { it }.uses(processWhileRunning)
        }

        // [state] also changes when a retrieve starts failing or recovers, which [observed] can't
        // see, so both have to be listened to.
        override fun addListener(listener: () -> Unit): Release = (observed + fetchError).addListener(listener)
    }

    private inner class ItemReader(
        val id: ID,
        refreshPolicy: RefreshPolicy,
    ) : SelfRefreshing<T?>(refreshPolicy) {
        override val log: Log? = this@ModelCache.log?.tag("$id")

        private val query: Query<T> = coverage.idQuery(id)

        override val socketCondition: Condition<T> get() = query.condition
        override fun cached(): WithTimestamp<T?>? =
            coverage.known(query)?.let { WithTimestamp(it.items.firstOrNull(), it.at) }

        override suspend fun retrieve() {
            multiget(id)
        }

        override fun isLive(cached: WithTimestamp<T?>): Boolean = itemIsLive(cached.item, cached.at)

        override fun equals(other: Any?): Boolean = other is ModelCache<*, *>.ItemReader
                && id == other.id
                && refreshPolicy == other.refreshPolicy

        override fun hashCode(): Int = id.hashCode() + refreshPolicy.hashCode()
    }

    private inner class ListReader(
        val query: Query<T>,
        refreshPolicy: RefreshPolicy,
    ) : SelfRefreshing<List<T>>(refreshPolicy), LimitReactiveList<T> {
        override val log: Log? = this@ModelCache.log?.tag("${query.condition} ${query.orderBy}")

        private var currentQuery: Query<T> = query

        override val socketCondition: Condition<T> get() = query.condition
        override fun cached(): WithTimestamp<List<T>>? =
            coverage.known(currentQuery)?.let { WithTimestamp(it.items, it.at) }

        override fun isLive(cached: WithTimestamp<List<T>>): Boolean = queryIsLive(query.condition, cached.at)

        override fun needsMore(): Boolean = coverage.known(currentQuery)?.partial == true

        override suspend fun retrieve() {
            queryInternal(currentQuery).getOrThrow()
        }

        override var limit: Int
            get() = currentQuery.limit
            @Deprecated("Use limit(n) instead, which reports when the new items have arrived.")
            set(value) {
                require(value > 0) { "A limit of $value asks the server for nothing." }
                currentQuery = currentQuery.copy(limit = value)
                // Nobody is awaiting the extra items, so let the polling loop pick them up.
                pollWait.interrupt()
            }

        override suspend fun limit(count: Int) {
            require(count > 0) { "A limit of $count asks the server for nothing." }
            currentQuery = currentQuery.copy(limit = count)

            // Nothing is known yet, so there is no edge to page from - read the list instead.
            val known = coverage.known(currentQuery) ?: return fetch()
            if (!known.partial) return
            if (!currentQuery.orderBy.all { it.pageable() }) return fetch()
            // A partial answer always has a boundary; that is what makes it partial.
            val boundary = coverage.boundary(currentQuery)!!

            recordingOutcome {
                val pageLimit = count - known.items.size
                val page = Query(
                    condition = Condition.And(listOf(currentQuery.condition, currentQuery.orderBy.after(boundary))),
                    orderBy = currentQuery.orderBy,
                    limit = pageLimit,
                )
                val order = currentQuery.orderBy.comparator!!
                var connects = true
                ask(page) { rows, at ->
                    val reached = coverage.boundary(currentQuery)
                    connects = coverage.known(currentQuery) != null && (reached == null || order.compare(reached, boundary) >= 0)
                    // Another page may have arrived first and reached further.
                    val extends = reached != null && (rows.size < pageLimit || order.compare(rows.last(), reached) > 0)
                    if (connects && extends && coverage.paged(currentQuery, boundary, rows, pageLimit, at)) wakeAfterStaleRow()
                }
                // The rows before the page were forgotten while it loaded.
                if (!connects) retrieve()
            }
        }

        // [after] can't say "comes later" for text sorted ignoring case, or for a null unless [NotNullOptic]
        // marks the sorted field itself as the nullable one.
        private fun SortPart<T>.pageable(): Boolean {
            val nullable = field.fields.filter { it.serializer.descriptor.isNullable }
            return !ignoreCase && (nullable.isEmpty() || (field is NotNullOptic<*, *> && nullable == listOf(field.fields.last())))
        }

        override fun equals(other: Any?): Boolean = other is ModelCache<*, *>.ListReader
                && query == other.query
                && refreshPolicy == other.refreshPolicy

        override fun hashCode(): Int = query.hashCode() + refreshPolicy.hashCode()
    }

    private inner class SummaryReader<V>(
        val key: Any,
        val condition: Condition<T>,
        val fields: List<AnyOptic<T>>,
        refreshPolicy: RefreshPolicy,
        val local: () -> WithTimestamp<V>? = { null },
        val request: suspend () -> V,
    ) : SelfRefreshing<V>(refreshPolicy) {
        override val log: Log? = this@ModelCache.log?.tag("$key")

        override val socketCondition: Condition<T> get() = condition

        // Claude: A value worked out from rows held is preferred unless the server's is newer and still good.
        @Suppress("UNCHECKED_CAST")
        override fun cached(): WithTimestamp<V>? {
            val stored = coverage.summary(key)
            val local = local()
            if (local != null && (stored == null || stored.stale || local.at >= stored.at)) return local
            return stored?.let { WithTimestamp(it.value as V, it.at) }
        }

        override fun needsMore(): Boolean = coverage.summary(key)?.stale == true && local() == null

        override val chasesChanges: Boolean get() = true

        override fun isLive(cached: WithTimestamp<V>): Boolean = queryIsLive(condition, cached.at)

        override suspend fun retrieve() {
            val at = scope.now()
            val value = request()
            coverage.summarized(key, condition, fields, value, at, receivedAt = scope.now())
        }

        override fun equals(other: Any?): Boolean = other is ModelCache<*, *>.SummaryReader<*>
                && key == other.key
                && refreshPolicy == other.refreshPolicy

        override fun hashCode(): Int = key.hashCode() + refreshPolicy.hashCode()
    }
}
