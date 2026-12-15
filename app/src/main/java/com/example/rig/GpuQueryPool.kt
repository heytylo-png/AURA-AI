package com.example.rig

/**
 * Context-owned, nonblocking timer-query lifecycle. Call only on its owning GL thread.
 * Backend must use the extension's 64-bit result API and report disjoint status.
 * Driver capability detection and device validation belong to the backend, not this pool.
 */
internal interface GpuQueryBackend {
    fun createQueries(count: Int): IntArray
    fun deleteQueries(ids: IntArray)
    fun begin(id: Int)
    fun end()
    fun available(id: Int): Boolean
    fun resultNs(id: Int): Long
    fun disjoint(): Boolean
}

internal class GpuQueryPool(
    private val backend: GpuQueryBackend,
    capacity: Int = 8,
) {
    private val ids = backend.createQueries(capacity.also { require(it > 0) })
    init { require(ids.size == capacity && ids.all { it != 0 } && ids.toSet().size == capacity) }
    private val states = IntArray(capacity)
    private val frames = LongArray(capacity)
    private val values = LongArray(capacity)
    private var active = -1
    private var closed = false
    var dropped = 0L
        private set
    var invalidated = 0L
        private set

    /** Start only when a slot is free; never wait for a result. */
    fun begin(frameId: Long): Boolean {
        check(!closed && active == -1)
        if (backend.disjoint()) invalidateOutstanding()
        val i = states.indexOfFirst { it == FREE }
        if (i < 0) {
            dropped++
            return false
        }
        backend.begin(ids[i])
        frames[i] = frameId
        active = i
        return true
    }

    /** Caller must pair every successful begin with end, including draw failure. */
    fun end() {
        check(!closed && active >= 0)
        backend.end()
        states[active] = PENDING
        active = -1
    }

    private fun invalidateOutstanding() {
        for (i in states.indices) {
            if (states[i] == PENDING) {
                states[i] = INVALID
                invalidated++
            } else if (states[i] == READY) {
                states[i] = FREE
                invalidated++
            }
        }
    }

    /**
     * Poll between queries. Quarantine invalidated in-flight IDs until availability;
     * never retrieve their result. Stage ready values until the final disjoint check
     * so no partially collected batch can escape after an observed disjoint.
     * Callback must not reenter the pool and should not allocate in the render path.
     */
    fun poll(consume: (frameId: Long, elapsedNs: Long) -> Unit) {
        check(!closed && active == -1)
        if (backend.disjoint()) invalidateOutstanding()
        for (i in states.indices) {
            if (states[i] != PENDING && states[i] != INVALID) continue
            if (backend.disjoint()) invalidateOutstanding()
            if (!backend.available(ids[i])) continue
            if (backend.disjoint()) invalidateOutstanding()
            if (states[i] == INVALID) {
                states[i] = FREE
                continue
            }
            values[i] = backend.resultNs(ids[i])
            states[i] = READY
            if (backend.disjoint()) invalidateOutstanding()
        }
        if (backend.disjoint()) invalidateOutstanding()
        for (i in states.indices) {
            if (states[i] != READY) continue
            states[i] = FREE
            if (values[i] < 0L) invalidated++ else consume(frames[i], values[i])
        }
    }

    /** Release with the owning context current. Pending queries need not be read. */
    fun close() {
        if (closed) return
        if (active >= 0) {
            backend.end()
            active = -1
        }
        backend.deleteQueries(ids)
        closed = true
    }

    private companion object {
        const val FREE = 0
        const val PENDING = 1
        const val INVALID = 2
        const val READY = 3
    }
}
