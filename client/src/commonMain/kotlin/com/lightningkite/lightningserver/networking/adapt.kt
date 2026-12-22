package com.lightningkite.lightningserver.networking

import com.lightningkite.kiteui.HttpMethod
import com.lightningkite.kiteui.TypedWebSocket
import com.lightningkite.kiteui.report
import com.lightningkite.lightningserver.db.BaseResourceUse
import com.lightningkite.lightningserver.typed.ClientWebSocket
import com.lightningkite.lightningserver.typed.RequestMetadata
import com.lightningkite.kotlinx.serialization.uri.encodeURIComponent
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.Signal
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext

public typealias LsHttpMethod = com.lightningkite.lightningserver.HttpMethod

public val LsHttpMethod.kiteUi: HttpMethod get() = when (this) {
    LsHttpMethod.GET -> HttpMethod.GET
    LsHttpMethod.PUT -> HttpMethod.PUT
    LsHttpMethod.POST -> HttpMethod.POST
    LsHttpMethod.PATCH -> HttpMethod.PATCH
    LsHttpMethod.DELETE -> HttpMethod.DELETE
    LsHttpMethod.HEAD -> HttpMethod.HEAD
    else -> throw IllegalArgumentException("Unsupported HttpMethod: $this")
}

public val HttpMethod.lightningServer: LsHttpMethod get() = when (this) {
    HttpMethod.GET -> LsHttpMethod.GET
    HttpMethod.POST -> LsHttpMethod.POST
    HttpMethod.PUT -> LsHttpMethod.PUT
    HttpMethod.PATCH -> LsHttpMethod.PATCH
    HttpMethod.DELETE -> LsHttpMethod.DELETE
    HttpMethod.HEAD -> LsHttpMethod.HEAD
}

/** Returns this URL with [metadata] appended as query parameters, since browsers cannot set WebSocket headers. */
internal fun String.withQuery(metadata: RequestMetadata): String {
    val entries = metadata.toList()
    return if (entries.isEmpty()) this
    else this + (if ('?' in this) '&' else '?') +
        entries.joinToString("&") { "${encodeURIComponent(it.first)}=${encodeURIComponent(it.second)}" }
}

/** Fails if this, put in a path, would name another endpoint: by a slash, or by `..`, which browsers resolve. */
internal fun String.requireOnePathSegment(): String = also {
    require('/' !in it && it != "." && it != "..") { "\"$it\" can't be part of a path, because it would name another endpoint." }
}

// WebSockets

private class SerializerSocket<SEND, RECEIVE>(
    val wraps: ClientWebSocket<String, String>,
    val json: Json,
    val send: KSerializer<SEND>,
    val receive: KSerializer<RECEIVE>
): ClientWebSocket<SEND, RECEIVE> {
    override val connected: SharedFlow<Boolean> get() = wraps.connected
    override fun connect() = wraps.connect()
    override fun close(code: Short, reason: String) = wraps.close(code, reason)
    override fun onOpen(action: () -> Unit) = wraps.onOpen(action)
    override fun onClose(action: (Short) -> Unit) = wraps.onClose(action)

    override fun onMessage(action: (RECEIVE) -> Unit) {
        wraps.onMessage {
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

    override fun send(data: SEND) = wraps.send(json.encodeToString(send, data))
}

/**
 * Bridges a [Reactive] into a [SharedFlow], preserving StateFlow-like semantics: with the default
 * [replay] of 1 a new subscriber immediately receives the current value and then every change,
 * rather than only seeing changes that happen after it subscribes.
 *
 * Listening to the source is scoped to subscribers - it begins when the first collector arrives and
 * stops when the last leaves, restarting cleanly if collectors come back later.
 */
public fun <T> Reactive<T>.toSharedFlow(
    context: CoroutineContext = Dispatchers.Unconfined,
    replay: Int = 1,
    extraBufferCapacity: Int = 0,
    onBufferOverflow: BufferOverflow = BufferOverflow.SUSPEND
): SharedFlow<T> {
    val fullContext = context + CoroutineExceptionHandler { _, throwable ->
        if (throwable !is CancellationException) {
            Reactive.reportException(throwable)
        }
    }

    var listener: (() -> Unit)? = null

    val flow = MutableSharedFlow<T>(replay, extraBufferCapacity, onBufferOverflow)

    fun CoroutineScope.startListening() {
        flow.subscriptionCount
            .map { it > 0 }
            .distinctUntilChanged()
            .onEach { isActive ->
                if (isActive) {
                    // Subscribe to changes first so nothing that fires while we seed is lost, then
                    // push the current value so new subscribers see the latest state right away.
                    listener = this@toSharedFlow.addListener {
                        this@toSharedFlow.state.onSuccess { flow.tryEmit(it) }
                    }
                    this@toSharedFlow.state.onSuccess { flow.tryEmit(it) }
                } else {
                    // No longer active, stop listening.  Clearing the reference lets a later
                    // subscriber restart listening via [startListening] below.
                    listener?.invoke()
                    listener = null
                    cancel()
                }
            }
            .launchIn(this)
    }

    return flow.onSubscription {
        if (listener == null) CoroutineScope(fullContext).startListening()
    }
}

private class ReactiveClientWebSocket<SEND, RECEIVE>(
    val wraps: ClientWebSocket<SEND, RECEIVE>
): TypedWebSocket<SEND, RECEIVE>, BaseResourceUse() {
    // Backed by an eager Signal rather than `remember { wraps.connected() }`: nothing ever
    // subscribes to `connected` itself (only to the socket as a whole, via `use(socket)`), and a
    // `remember{}` only computes while it has listeners. A raw, unsubscribed `.state` read - which
    // is exactly how SharedCollectionUpdatesSocket.updateCondition() checks this - would otherwise
    // permanently see `notActive`, since reactive 7 removed Remember's old dead-read fallback that
    // used to mask this. A Signal is always current regardless of listener count.
    private val _connected = Signal(false)
    override val connected: Reactive<Boolean> = _connected

    init {
        wraps.onOpen { _connected.value = true }
        wraps.onClose { _connected.value = false }
    }

    override fun activate() {
        wraps.connect()
    }

    override fun deactivate() {
        wraps.close(1000, "Closing because no one is listening")
    }

    override fun close(code: Short, reason: String) = wraps.close(code, reason)
    override fun onClose(action: (Short) -> Unit) = wraps.onClose(action)
    override fun onMessage(action: (RECEIVE) -> Unit) = wraps.onMessage(action)
    override fun onOpen(action: () -> Unit) = wraps.onOpen(action)
    override fun send(data: SEND) = wraps.send(data)
}

private class LightningServerWebSocket<SEND, RECEIVE>(
    val wraps: TypedWebSocket<SEND, RECEIVE>
): ClientWebSocket<SEND, RECEIVE> {
    override val connected: SharedFlow<Boolean> by lazy { wraps.connected.toSharedFlow() }

    /** Non-null exactly while this socket holds a use of [wraps]. */
    private var endUse: (() -> Unit)? = null

    /** Idempotent, so repeated connects can't stack up uses that [close] could never balance. */
    override fun connect() {
        if (endUse == null) endUse = wraps.beginUse()
    }

    /**
     * Releasing the use is what actually stops the socket - [TypedWebSocket.close] only drops the
     * current connection, and a use still held tells the retry loop to redial immediately, so a
     * released [close] would otherwise reconnect forever.  Releasing first also means the retry
     * loop already knows to stay down by the time the close is delivered.
     *
     * Idempotent, and leaves this socket able to [connect] again later.
     */
    override fun close(code: Short, reason: String) {
        endUse?.invoke()
        endUse = null
        wraps.close(code, reason)
    }
    override fun onClose(action: (Short) -> Unit) = wraps.onClose(action)
    override fun onOpen(action: () -> Unit) = wraps.onOpen(action)
    override fun onMessage(action: (RECEIVE) -> Unit) = wraps.onMessage(action)
    override fun send(data: SEND) = wraps.send(data)
}

public fun <S, R> ClientWebSocket<String, String>.typed(json: Json, send: KSerializer<S>, receive: KSerializer<R>): ClientWebSocket<S, R> = SerializerSocket(this, json, send, receive)

public fun <S, R> ClientWebSocket<S, R>.toTypedWebSocket(): TypedWebSocket<S, R> =
    if (this is LightningServerWebSocket<S, R>) wraps
    else ReactiveClientWebSocket(this)

public fun <S, R> TypedWebSocket<S, R>.toClientWebSocket(): ClientWebSocket<S, R> =
    if (this is ReactiveClientWebSocket<S, R>) wraps
    else LightningServerWebSocket(this)