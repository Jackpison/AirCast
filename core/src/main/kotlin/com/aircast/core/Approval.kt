package com.aircast.core

/**
 * Lets an unknown Apple device finish connecting while the viewer decides, and keeps back what it shows until then.
 * Making the device wait instead would run into its patience: it gives up, and the owner has to try again.
 */
class Approval(private val access: AccessControl, private val onAnswer: (allowed: Boolean) -> Unit) {
    private val lock = Object()
    private val held = ArrayList<() -> Unit>()
    private var heldBytes = 0
    private var full = false
    private var asking: String? = null
    private var ticket = 0

    val isWaiting get() = synchronized(lock) { asking != null }

    fun isAbout(id: String) = synchronized(lock) { asking == id }

    /** Whether the device [id] may go on connecting for now. */
    fun begin(id: String, name: String): Boolean = synchronized(lock) {
        if (asking == id) { drop(); return true } // the same device, trying again
        if (asking != null || access.turnedAway(id, name)) return false
        asking = id
        drop()
        val mine = ++ticket
        Thread({
            val yes = access.ask(id, name, "AirPlay", 30_000)
            synchronized(lock) {
                if (mine != ticket) return@Thread
                val pictures = held.toList()
                val lost = full
                asking = null
                drop()
                onAnswer(yes && !lost)
                if (yes && !lost) pictures.forEach { it() }
                lock.notifyAll()
            }
        }, "AirCast-approval").apply { isDaemon = true }.start()
        true
    }

    /** Keeps [action] for later while the question is open. False when it is not. */
    fun hold(bytes: Int, action: () -> Unit): Boolean = synchronized(lock) {
        if (asking == null) return false
        heldBytes += bytes
        if (heldBytes > LIMIT) { drop(); full = true }
        if (!full) held += action
        true
    }

    /** Waits for an open question, and says whether what follows may happen. */
    fun await(isAllowed: () -> Boolean): Boolean = synchronized(lock) { while (asking != null) lock.wait(); isAllowed() }

    /** The device has stopped sending, but may still be there. */
    fun drop() = synchronized(lock) { held.clear(); heldBytes = 0; full = false }

    /** The device has gone, and its question with it. */
    fun cancel() {
        val id = synchronized(lock) { val a = asking ?: return; asking = null; ticket++; drop(); lock.notifyAll(); a }
        access.cancel(id)
    }

    private companion object { const val LIMIT = 24_000_000 }
}
