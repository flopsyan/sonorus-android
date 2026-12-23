package org.sonorus.player

/** Decides how long to wait before trying the audio output again, and when to give up. */
internal class AudioRetry {
    private var startedAt = 0L
    private var lastAt: Long? = null
    private var tries = 0

    /** The pause before the next try after a failure at [now], or null once it is time to stop. */
    fun failed(now: Long): Long? {
        val last = lastAt
        if (last == null || now - last > NEW_RUN_AFTER_MS) {
            startedAt = now
            tries = 0
        }
        lastAt = now
        val pause = PAUSES_MS.getOrNull(tries)?.takeIf { now - startedAt < GIVE_UP_AFTER_MS }
        tries += 1
        // The next press of play starts over with every try.
        if (pause == null) lastAt = null
        return pause
    }

    companion object {
        /** A local song that has not started after this long is stuck: a file needs a fraction of it. */
        const val STUCK_AFTER_MS = 8_000L
        private val PAUSES_MS = listOf(500L, 1_000L, 2_000L)
        /** Shorter than [STUCK_AFTER_MS], so a player that hangs gets one more try and not three. */
        private const val GIVE_UP_AFTER_MS = 5_000L
        /** Longer than media3 takes to report a frozen playhead (10 s), or every hang would count as the first. */
        private const val NEW_RUN_AFTER_MS = 20_000L
    }
}
