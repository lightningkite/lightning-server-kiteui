package com.lightningkite.lightningserver.networking

import com.lightningkite.kiteui.*
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.lightningserver.*
import com.lightningkite.lightningserver.typed.BulkRequest
import com.lightningkite.lightningserver.typed.BulkResponse
import com.lightningkite.lightningserver.typed.ClientWebSocket
import com.lightningkite.lightningserver.typed.Fetcher
import com.lightningkite.lightningserver.typed.RequestMetadata
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.AppScope
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.extensions.invokeAllSafe
import com.lightningkite.services.data.StringArrayFormat
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

// Claude: a function rather than a secondary constructor, whose JVM signature would clash with the primary's.
@Deprecated("Use metadata", ReplaceWith("BulkFetcher(httpBulk, wsMultiplex, json, pingTime, delay, log, metadata = { for ((name, value) in calculator()) append(name, value) })"))
public fun BulkFetcher(
    httpBulk: String,
    wsMultiplex: String,
    json: Json = DefaultJson,
    pingTime: Duration = 5_000.milliseconds,
    delay: Duration = 10.milliseconds,
    log: Log? = null,
    calculator: suspend () -> List<Pair<String, String>>,
): BulkFetcher = BulkFetcher(httpBulk, wsMultiplex, json, pingTime, delay, log, metadata = { for ((name, value) in calculator()) append(name, value) })

@OptIn(ExperimentalSerializationApi::class)
public class BulkFetcher(
    public val httpBulk: String,
    public val wsMultiplex: String,
    public val json: Json = DefaultJson,
    public val pingTime: Duration = 5_000.milliseconds,
    // Only needs to gather the calls a screen makes in one pass, and every step of a chain of reads
    // that each depend on the last pays it again.
    public val delay: Duration = 10.milliseconds,
    public val log: Log? = null,
    public val metadata: suspend RequestMetadata.() -> Unit = {},
) : Fetcher {
    private val stringArrayFormat = StringArrayFormat(json.serializersModule)
    override fun <T> url(value: T, serializer: KSerializer<T>): String {
        val segment = stringArrayFormat.encodeToString(serializer, value).requireOnePathSegment()
        // The server splits a bulk request's path from its query here, and decodes neither.
        require('?' !in segment) { "\"$segment\" can't be part of a bulk request's path, because it has a question mark." }
        return segment
    }

    override fun withMetadata(block: suspend RequestMetadata.() -> Unit): Fetcher =
        BulkFetcher(httpBulk, wsMultiplex, json, pingTime, delay, log, metadata = { metadata(); block() })

    private var fetchQueue = HashMap<String, Pair<BulkRequest, CancellableContinuation<BulkResponse>>>()
    private var scheduled = false

    override suspend fun <I, O> invoke(
        url: String,
        method: com.lightningkite.lightningserver.HttpMethod,
        inSerializer: KSerializer<I>,
        body: I,
        outSerializer: KSerializer<O>,
    ): O {
        val id = Uuid.random().toString()

        val req = BulkRequest(
            url,
            method = method.toString(),
            body =
                if (inSerializer.descriptor.serialName == "kotlin.Unit") null
                else json.encodeToString(inSerializer, body)
        )

        if (!scheduled) {
            scheduled = true
            AppScope.launch {
                delay(delay)
                fetch()
            }
        }

        return suspendCancellableCoroutine { cont ->
            fetchQueue[id] = req to cont
        }.let { it: BulkResponse ->
            @Suppress("UNCHECKED_CAST")
            if (it.error == null && outSerializer.descriptor.serialName == Unit.serializer().descriptor.serialName) Unit as O
            else if (it.result != null) json.decodeFromString(outSerializer, it.result!!)
            else throw LsErrorException(it.error ?: LSError(it.error?.http ?: 0))
        }
    }

    private suspend fun fetch() {
        val todo = fetchQueue
        fetchQueue = HashMap()
        scheduled = false
        try {
            connectivityFetch(
                url = httpBulk,
                method = HttpMethod.POST.kiteUi,
                headers = { HttpHeaders(RequestMetadata().apply { metadata() }.toList()) },
                body = RequestBodyText(
                    json.encodeToString(
                        MapSerializer(String.serializer(), BulkRequest.serializer()),
                        todo.mapValues { it.value.first }
                    ),
                    "application/json"
                )
            ).let { it: RequestResponse ->
                if (!it.ok) {
                    val failed = Exception(it.status.toString() + ": " + it.text())
                    todo.values.forEach { it.second.resumeWithException(failed) }
                } else {
                    val responses = json.decodeFromString<Map<String, BulkResponse>>(it.text())
                    todo.forEach {
                        responses[it.key]?.let { response ->
                            it.value.second.resume(response)
                        } ?: it.value.second.resumeWithException(Exception("Bulk key ${it.key} not found"))
                    }
                }
            }
        } catch (e: Exception) {
            todo.values.forEach { it.second.resumeWithException(e) }
        }
    }

    public val wsMuxer: TypedWebSocket<MultiplexMessage, MultiplexMessage> = retryWebSocket(
        underlyingSocket = { webSocket(wsMultiplex.withQuery(RequestMetadata().apply { metadata() })) },
        pingTime = pingTime.inWholeMilliseconds,
        log = log
    ).typedWithDebug(json, MultiplexMessage.serializer(), MultiplexMessage.serializer())

    private val multiplexed = MultiplexedSocket(wsMuxer, log)

    override fun <I, O> webSocket(
        url: String,
        inSerializer: KSerializer<I>,
        outSerializer: KSerializer<O>,
    ): ClientWebSocket<I, O> =
        multiplexed.channel(url).typed(json, inSerializer, outSerializer)

    private fun <SEND, RECEIVE> RetryWebSocket.typedWithDebug(
        json: Json,
        send: KSerializer<SEND>,
        receive: KSerializer<RECEIVE>,
        log: Log? = null,
    ): TypedWebSocket<SEND, RECEIVE> = object : TypedWebSocket<SEND, RECEIVE> {
        override val connected: Reactive<Boolean>
            get() = this@typedWithDebug.connected

        override fun beginUse(): () -> Unit = this@typedWithDebug.beginUse()
        override fun close(code: Short, reason: String) = this@typedWithDebug.close(code, reason)
        override fun onOpen(action: () -> Unit) = this@typedWithDebug.onOpen(action)
        override fun onClose(action: (Short) -> Unit) = this@typedWithDebug.onClose(action)
        override fun onMessage(action: (RECEIVE) -> Unit) {
            this@typedWithDebug.onMessage {
                if(log != null && it.startsWith("!!! DEBUG AWS INFO !!! - ")) {
                    log.log("AWS: " + it.substringAfter("!!! DEBUG AWS INFO !!! - "))
                    return@onMessage
                }
                try {
                    action(json.decodeFromString(receive, it))
                } catch (e: CancellationException) {
                    /*squish*/
                } catch (e: Exception) {
                    @OptIn(ExperimentalSerializationApi::class)
                    Exception(
                        "Failed to decode message; expected a ${receive.descriptor.serialName} but got '${it.take(150)}'",
                        e
                    ).report()
                }
            }
        }

        override fun send(data: SEND) {
            this@typedWithDebug.send(json.encodeToString(send, data))
        }
    }
}

/**
 * Manages multiplex channels over a single shared [muxer] socket.
 *
 * A channel is opened by sending a "start" frame tagged with a channel id, closed with an "end"
 * frame, and carries data frames in between; many channels share one physical socket.
 *
 * Message dispatch goes through a single listener on [muxer] keyed by channel id (see [channels]),
 * rather than one listener per channel.  This means a channel releases its routing structurally by
 * removing itself from [channels] on close - there is no per-channel listener that could leak.
 * Channels are reusable: [WebSocketChannel.close] is idempotent, sends exactly one "end" frame, and
 * leaves the channel able to [WebSocketChannel.connect] again later.
 */
/**
 * How long to wait for the server to answer a "start" before asking again.
 *
 * Matches the acknowledgement timeout [com.lightningkite.lightningserver.db.SharedCollectionUpdatesSocket]
 * uses for its own subscribe, for the same reason and at the same layer of the same connection.
 */
private val START_ACK_TIMEOUT = 4.seconds

internal class MultiplexedSocket(
    private val muxer: TypedWebSocket<MultiplexMessage, MultiplexMessage>,
    private val log: Log? = null,
) {
    /** Active channels keyed by their channel id; the dispatch listener routes messages by this. */
    private val channels = HashMap<String, WebSocketChannel>()

    init {
        if (debugMode && log != null) {
            muxer.onOpen {
                muxer.send(MultiplexMessage(channel = "debug", start = true))
            }
        }
        muxer.onMessage { message ->
            if (log != null && message.channel == "debug") log.log("Multiplex debug: $message")
            channels[message.channel]?.handleMessage(message)
        }
        // When the transport drops, notify every active channel so they reset and re-subscribe
        // once it reconnects.  Channels stay registered (only an explicit close removes them).
        muxer.onClose {
            channels.values.toList().forEach { it.handleParentClose() }
        }
    }

    /** Creates a new (not-yet-connected) multiplex channel for [url]. */
    fun channel(url: String): ClientWebSocket<String, String> = WebSocketChannel(url)

    private inner class WebSocketChannel(url: String) : ClientWebSocket<String, String> {
        val path = url.substringBefore('?')

        val params = url.substringAfter('?', "")
            .split('&')
            .map { it.substringBefore('=') to it.substringAfter('=') }
            .groupBy({ it.first }, { it.second })


        private val connectedSignal = Signal(false)
        override val connected = connectedSignal.toSharedFlow()

        val channel = Uuid.random().toString()

        /** Dispatched from the single muxer listener for messages on this [channel]. */
        fun handleMessage(message: MultiplexMessage) {
            if (message.start) {
                opening?.cancel()
                opening = null
                connectedSignal.value = true
                onOpenList.invokeAllSafe()
            }
            message.data?.let { data ->
                onMessageList.toList().forEach { it(data) }
            }
            if (message.end) {
                connectedSignal.value = false
                onCloseList.toList().forEach { it(-1) }
            }
        }

        /**
         * Called when the underlying multiplex transport drops.  The channel stays registered so
         * [lifecycle] re-sends its "start" frame once the transport reconnects.
         */
        fun handleParentClose() {
            connectedSignal.value = false
            onCloseList.toList().forEach { it(-1) }
        }

        private val shouldBeOn = Signal(false)
        private var closeChannel: (() -> Unit)? = null

        override fun connect() {
            shouldBeOn.value = true
            channels[channel] = this
            if (closeChannel == null) closeChannel = muxer.beginUse()
        }

        /**
         * Asks for the channel whenever it should be on and the transport is connected but it isn't
         * open yet - covering both the initial subscribe and re-subscribing after a transport
         * reconnect.  Closing sends its single "end" frame explicitly in [close], not here, to
         * guarantee exactly one close frame.  This scope lives for the lifetime of the channel
         * (never cancelled) so the channel can be closed and reconnected repeatedly.
         */
        val lifecycle = CoroutineScope(Job()).apply {
            reactive {
                val shouldBeOn = shouldBeOn()
                val isOn = connectedSignal()
                val parentConnected = muxer.connected()
                if (shouldBeOn && parentConnected && !isOn) requestStart()
            }
        }

        /** The loop currently asking for this channel, if any.  See [requestStart]. */
        private var opening: Job? = null

        /**
         * Sends the "start" frame and keeps sending it until the server answers.
         *
         * A "start" is a request, not a handshake: the server's own "start" coming back is the only
         * confirmation there is, and nothing else here would ever ask again.  A frame lost in the
         * churn around a reconnect therefore leaves this one channel shut for the life of the
         * session while the transport stays connected and every other channel carries on - which
         * reads as a single screen frozen for no reason rather than as a connection problem.
         *
         * Only the conditions that made it worth asking keep it asking, so this stops on its own
         * once the channel opens, the transport drops, or the channel is closed.
         */
        private fun requestStart() {
            // Replaced rather than left alone: this is only called when something has changed that
            // makes asking right, and an older loop may be part-way through a wait it no longer has
            // any reason to finish - which is exactly the reconnect case.
            opening?.cancel()
            opening = lifecycle.launch {
                while (
                    isActive &&
                    shouldBeOn.value &&
                    muxer.connected.state.getOrNull() == true &&
                    !connectedSignal.value
                ) {
                    log?.log("Requesting channel $channel for $path")
                    muxer.send(
                        MultiplexMessage(
                            channel = channel,
                            path = path,
                            queryParams = params,
                            start = true
                        )
                    )
                    delay(START_ACK_TIMEOUT)
                }
            }
        }

        override fun close(code: Short, reason: String) {
            // Idempotent: a channel that's already off has nothing to close.
            if (!shouldBeOn.value) return
            shouldBeOn.value = false
            // Exactly one "end" frame.  A no-op send if the transport is already down.
            muxer.send(
                MultiplexMessage(
                    channel = channel,
                    path = path,
                    queryParams = params,
                    end = true
                )
            )
            connectedSignal.value = false
            onCloseList.toList().forEach { it(-1) }
            channels.remove(channel)
            closeChannel?.invoke()
            closeChannel = null
            opening?.cancel()
            opening = null
            // [lifecycle] is intentionally NOT cancelled so the channel can be reconnected.
        }

        override fun send(data: String) {
            muxer.send(
                MultiplexMessage(
                    channel = channel,
                    data = data,
                )
            )
        }

        val onOpenList = ArrayList<() -> Unit>()
        val onMessageList = ArrayList<(String) -> Unit>()
        val onCloseList = ArrayList<(Short) -> Unit>()

        override fun onOpen(action: () -> Unit) {
            onOpenList.add(action)
        }

        override fun onMessage(action: (String) -> Unit) {
            onMessageList.add(action)
        }

        override fun onClose(action: (Short) -> Unit) {
            onCloseList.add(action)
        }
    }
}
