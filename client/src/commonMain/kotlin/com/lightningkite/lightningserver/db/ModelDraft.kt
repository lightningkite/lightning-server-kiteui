package com.lightningkite.lightningserver.db

import com.lightningkite.lightningdb.modification
import com.lightningkite.reactive.context.awaitOnce
import com.lightningkite.reactive.core.Draft
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.ReactiveState
import com.lightningkite.reactive.core.ReactiveWithMutableValue
import com.lightningkite.reactive.core.Release
import com.lightningkite.reactive.core.Signal
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.withWrite
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.Modification
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public fun <T : HasId<ID>?, ID : Comparable<ID>> Reactive<ModelStore.Reference<T & Any, ID>>.draftOrElse(
    notFound: (ModelStore.Reference<T & Any, ID>) -> T,
): Draft<T> = ModelDraft(this, notFound)

public fun <T : HasId<ID>, ID : Comparable<ID>> Reactive<ModelStore.Reference<T, ID>>.draftOrNull(): Draft<T?> =
    draftOrElse { null }

public fun <T : HasId<ID>, ID : Comparable<ID>> Reactive<ModelStore.Reference<T, ID>>.draftOrThrow(): Draft<T> =
    draftOrElse { throw NoSuchElementException("${it.store.serializer.descriptor.serialName} ${it.id} does not exist") }

// Claude: Holds only the user's edits, so live changes to other fields keep showing and publish sends just the edits.
internal class ModelDraft<T : HasId<ID>?, ID : Comparable<ID>>(
    private val ref: Reactive<ModelStore.Reference<T & Any, ID>>,
    private val notFound: (ModelStore.Reference<T & Any, ID>) -> T,
) : Draft<T>, ReactiveWithMutableValue<T> {
    /** Edits to the record [id]: [sending] is being published, and [unsent] was made on top of it. */
    private data class Edits<T, ID>(val id: ID, val sending: Modification<T>?, val unsent: Modification<T>?)

    private val edits = Signal<Edits<T & Any, ID>?>(null)
    private val publishing = Mutex()

    private fun editsTo(id: ID): Edits<T & Any, ID>? = edits.value?.takeIf { it.id == id }

    private fun hold(new: Edits<T & Any, ID>) {
        edits.value = new.takeUnless { it.sending == null && it.unsent == null }
    }

    private val live: Reactive<T> = remember {
        val ref = ref()
        ref() ?: notFound(ref)
    }

    private val shown: Reactive<T> = remember {
        val live = live()
        val edits = edits()?.takeIf { it.id == ref().id }
        if (live == null || edits == null) live
        else listOfNotNull(edits.sending, edits.unsent).fold<_, T & Any>(live) { value, edit -> edit(value) }
    }

    override val state: ReactiveState<T> get() = shown.state
    override fun addListener(listener: () -> Unit): Release = shown.addListener(listener)

    override fun valueSet(value: T) {
        val ref = ref.state.getOrNull()
        val live = live.state.getOrNull()
        check(ref != null && live != null && value != null) { "A draft can only be edited while it holds a record" }
        val sending = editsTo(ref.id)?.sending
        hold(Edits(ref.id, sending, unsent = modification(ref.store.serializer, sending?.invoke(live) ?: live, value)))
    }

    override val published: MutableReactive<T> = live.withWrite { ref.awaitOnce().set(it) }

    override val changesMade: Reactive<Boolean> = remember { edits()?.let { it.id == ref().id } == true }

    override suspend fun publish(): T = publishing.withLock {
        val ref = ref.awaitOnce()
        // Claude: A missing record is shown via notFound, so publishing creates it.
        val creating = if (ref.awaitOnce() == null) awaitOnce() else null
        val sending = editsTo(ref.id)?.unsent
        if (sending != null) hold(Edits(ref.id, sending, unsent = null))
        val saved = try {
            when {
                creating != null -> ref.upsert(creating)
                sending != null -> ref.modify(sending)
                else -> ref.awaitOnce() ?: notFound(ref)
            }
        } catch (e: Throwable) {
            editsTo(ref.id)?.let { hold(it.copy(sending = null, unsent = Modification.Chain(listOfNotNull(it.sending, it.unsent)))) }
            throw e
        }
        editsTo(ref.id)?.let { hold(it.copy(sending = null)) }
        saved
    }

    override fun cancel() {
        edits.value = null
    }
}
