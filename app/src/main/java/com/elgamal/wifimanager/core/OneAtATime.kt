package com.elgamal.wifimanager.core

/**
 * Lets one command run at a time without ever getting stuck.
 * The hold is let go when the command ends, however it ends, and also on its own after [maxMs],
 * so a command that hangs can never block the next tap. It lives only in memory.
 */
class OneAtATime(private val maxMs: Long, private val clock: () -> Long = System::currentTimeMillis) {
    private var startedAt: Long? = null
    private var holder = 0L

    /** A ticket for the new command, or null while another one is still running (and not past [maxMs]). */
    @Synchronized fun tryStart(): Long? {
        val s = startedAt
        if (s != null && clock() - s < maxMs) return null
        startedAt = clock(); holder++
        return holder
    }

    /** Let go; only the command that holds it can let go, so an old one that ends late can't free a new one. */
    @Synchronized fun done(ticket: Long) { if (ticket == holder) startedAt = null }

    /** Seconds the running command has taken so far, or null when nothing runs. */
    @Synchronized fun runningSeconds(): Long? = startedAt?.let { s -> (clock() - s).takeIf { it < maxMs }?.div(1000) }
}
