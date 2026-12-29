package com.aircast.core

import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class AccessMode { OPEN, ASK, PIN }

data class KnownDevice(val id: String, val name: String)

/** Decides which devices may use the TV. */
class AccessControl(
    private val store: Store,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    interface Store {
        val mode: AccessMode
        fun load(): List<KnownDevice>
        fun save(devices: List<KnownDevice>)
    }

    /** Someone is waiting for an answer on the TV. */
    class Request internal constructor(val id: String, val name: String, val via: String) {
        internal val done = CountDownLatch(1)
        @Volatile internal var allowed = false

        fun answer(allow: Boolean) { allowed = allow; done.countDown() }
    }

    /** Shows [Request] on screen; null takes the question away again. */
    @Volatile var onAsk: ((Request?) -> Unit)? = null

    /** Shows a PIN on screen; null hides it. */
    @Volatile var onPin: ((String?) -> Unit)? = null

    private val random = SecureRandom()
    private val asking = Any()
    private val refusedUntil = ConcurrentHashMap<String, Long>()
    private var pin: String? = null
    private var pinExpires = 0L
    private var failures = 0
    private var lockedUntil = 0L

    val mode get() = store.mode
    fun devices(): List<KnownDevice> = store.load()
    fun isKnown(id: String) = id.isNotEmpty() && store.load().any { it.id == id }

    @Synchronized fun remember(id: String, name: String) {
        if (id.isNotEmpty()) store.save((store.load().filter { it.id != id } + KnownDevice(id, name.take(60))).takeLast(50))
    }

    @Synchronized fun forget(id: String) = store.save(store.load().filter { it.id != id })
    @Synchronized fun forgetAll() = store.save(emptyList())

    /** Asks on the TV if needed. Blocks up to [timeoutMs], and no answer means no. */
    fun ask(id: String, name: String, via: String, timeoutMs: Long): Boolean {
        if (store.mode == AccessMode.OPEN || isKnown(id)) return true
        val show = onAsk ?: return false
        if ((refusedUntil[id] ?: 0) > clock()) return false // a refused device cannot nag
        synchronized(asking) { // one question at a time
            if (isKnown(id)) return true
            val request = Request(id, name.take(60).ifEmpty { "Unknown device" }, via)
            show(request)
            val answered = request.done.await(timeoutMs, TimeUnit.MILLISECONDS)
            show(null)
            if (request.allowed) remember(id, name) else if (answered) refusedUntil[id] = clock() + REFUSAL_MS
            return request.allowed
        }
    }

    /** Shows a PIN and returns it; the same one is reused while it is still valid. */
    @Synchronized fun showPin(): String {
        val now = clock()
        val code = pin?.takeIf { now < pinExpires } ?: "%04d".format(random.nextInt(10_000)).also { pin = it; failures = 0 }
        pinExpires = now + PIN_MS
        onPin?.invoke(code)
        return code
    }

    /** Five wrong guesses throw the PIN away and pause PIN entry for a minute. */
    @Synchronized fun checkPin(id: String, name: String, entered: String): Boolean {
        val now = clock()
        val expected = pin
        if (now < lockedUntil || expected == null || now >= pinExpires) return false
        if (entered == expected) {
            pin = null
            onPin?.invoke(null)
            remember(id, name)
            return true
        }
        if (++failures >= 5) {
            pin = null
            lockedUntil = now + LOCK_MS
            onPin?.invoke(null)
        }
        return false
    }

    @get:Synchronized val isLocked get() = clock() < lockedUntil

    private companion object {
        const val PIN_MS = 120_000L
        const val LOCK_MS = 60_000L
        const val REFUSAL_MS = 30_000L
    }
}
