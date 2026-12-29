package dev.ely.gamepad

/** What the interface shows about the connection. [latency] is the round trip in milliseconds. */
data class LinkStatus(val connected: Boolean, val text: String, val latency: Int? = null)

/**
 * A way of getting the controller state to the PC. Only the newest state matters, so a slow
 * transport skips intermediate states instead of queueing them.
 */
abstract class Link(private var state: PadState, private val onStatus: (LinkStatus) -> Unit) {
    @Volatile
    protected var running = true
        private set

    private val lock = Object()
    private var changed = true

    fun send(newState: PadState) = synchronized(lock) {
        state = newState
        changed = true
        lock.notify()
    }

    /** Waits until the state changes, or [keepAlive] ms pass. */
    protected fun next(keepAlive: Long): PadState = synchronized(lock) {
        if (!changed && running) lock.wait(keepAlive)
        changed = false
        state
    }

    protected fun report(status: LinkStatus) {
        if (running) onStatus(status)
    }

    open fun stop() = synchronized(lock) {
        running = false
        lock.notify()
    }
}
