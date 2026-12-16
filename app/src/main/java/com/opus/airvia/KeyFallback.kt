package com.opus.airvia

/**
 * Decides, per volume key, whether the opt-in accessibility service
 * ([VolumeKeyService]) leaves the key alone or takes it over (issue #5).
 *
 * The primary path is Airvia's remote-volume media session
 * ([VolumeKeys]): Android routes the hardware keys to it and its
 * VolumeProvider steps the speaker. That works on most phones. On some
 * (seen on Xiaomi HyperOS) a foreground app's own session wins and the
 * key reaches the phone stream instead. So the service is a FALLBACK:
 *
 *  - PROBE (default while casting): every key is passed through. If
 *    the provider callback doesn't follow within [PROBE_WINDOW_MS], the
 *    key missed our session: switch to INTERCEPT for the rest of the
 *    cast and report how many steps leaked so the caller can apply
 *    them to the speaker.
 *  - INTERCEPT: keys are consumed and handled by the caller. Used after
 *    a leak in this cast, or from the start when a leak was seen on
 *    this phone before (the caller remembers that).
 *  - Not casting: keys always pass.
 *
 * Pure logic (no Android types), main-thread only; times are any
 * monotonic millisecond clock.
 */
class KeyFallback {
    enum class Decision { PASS, CONSUME }

    /** What this cast's probing found out, if anything yet. */
    enum class Outcome { UNKNOWN, ROUTED, LEAKED }

    var outcome: Outcome = Outcome.UNKNOWN
        private set

    var intercepting: Boolean = false
        private set

    private var casting = false
    private var pendingSince = -1L
    private var pendingSteps = 0

    fun onCastStart(rememberedLeak: Boolean) {
        casting = true
        intercepting = rememberedLeak
        outcome = Outcome.UNKNOWN
        clearPending()
    }

    fun onCastStop() {
        casting = false
        intercepting = false
        outcome = Outcome.UNKNOWN
        clearPending()
    }

    /** A volume key went down; [direction] is +1 or -1. */
    fun onKeyDown(direction: Int, now: Long): Decision {
        if (!casting) return Decision.PASS
        if (intercepting) return Decision.CONSUME
        if (pendingSince < 0) pendingSince = now
        pendingSteps += direction
        return Decision.PASS
    }

    /** Airvia's VolumeProvider was called: the key reached our session. */
    fun onProviderCallback(@Suppress("UNUSED_PARAMETER") now: Long) {
        if (!casting || intercepting || pendingSince < 0) return
        outcome = Outcome.ROUTED
        clearPending()
    }

    /**
     * Run [PROBE_WINDOW_MS] after a passed key. Returns null while there
     * is nothing to decide, or the number of leaked steps (may be 0)
     * when the key is judged to have missed our session — from then on
     * [intercepting] is true.
     */
    fun onCheck(now: Long): Int? {
        if (!casting || intercepting || pendingSince < 0) return null
        if (now - pendingSince < PROBE_WINDOW_MS) return null
        val leaked = pendingSteps
        clearPending()
        intercepting = true
        outcome = Outcome.LEAKED
        return leaked
    }

    private fun clearPending() {
        pendingSince = -1L
        pendingSteps = 0
    }

    companion object {
        /** How long a passed key may take to reach our VolumeProvider.
         *  Binder round trips are a few ms; this is generous, and a
         *  wrong "leak" verdict only means the fallback takes over. */
        const val PROBE_WINDOW_MS = 400L
    }
}
