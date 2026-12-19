package com.opus.airvia

/**
 * Pure decision logic for automatic volume-key re-claim (1.3.2,
 * issue #5 follow-up): when does Airvia re-assert its remote-volume
 * media session after another app's session took the keys?
 *
 * Background: Android re-picks the default volume session
 * continuously, ranking by active flag, playback state, and state
 * recency. The 1.3.1 heartbeat (fresh STATE_PLAYING every 4 s) fixes
 * staleness — a long cast no longer decays — but it cannot displace
 * a foreground app's session while that app is actively playing.
 * GlebOlden's log_2 proves the shape: a ~90 s window with no volume
 * command reaching the TV after switching source apps mid-cast,
 * recovery only when the new app's session went quiet.
 *
 * So the re-assert fires ONLY on the transition foreign-playing ->
 * not-playing while a cast is live. While a foreign app IS playing,
 * doing nothing is the correct behaviour (OS arbitration); while
 * nothing is casting, the tracker resets so idle session churn
 * never arms a stale transition.
 *
 * Android-free so the JVM suites can pin the matrix.
 */
object SessionReclaim {

    /** Stateful tracker: feed it the foreign-playing flag on every
     *  active-session-list change; it answers whether to re-assert
     *  the volume session now. */
    class Tracker {
        /** Last observed foreign-playing value (null = never seen). */
        private var lastForeignPlaying: Boolean? = null

        /**
         * @param casting whether any cast session is live right now.
         * @param foreignPlaying whether any non-Airvia session is
         *   currently PLAYING.
         * @return true when the caller should re-assert the volume
         *   session (VolumeKeys.refresh()).
         */
        fun update(casting: Boolean, foreignPlaying: Boolean): Boolean {
            if (!casting) {
                lastForeignPlaying = null
                return false
            }
            val prev = lastForeignPlaying
            lastForeignPlaying = foreignPlaying
            // Re-assert exactly once, on the falling edge.
            return prev == true && !foreignPlaying
        }

        /** For tests: what the tracker currently believes. */
        fun lastSeen(): Boolean? = lastForeignPlaying
    }

    /**
     * Re-ranking decision (1.3.15, issue #11 round 3): when does Airvia
     * re-bump its remote-volume session to the top of the system's
     * session stack?
     *
     * Background (round-2 research): AOSP only re-ranks a session when
     * its state TRANSITIONS into PLAYING from a non-priority state.
     * Re-publishing PLAYING while already PLAYING never moves it, so
     * the 4 s heartbeat cannot defend the ranking against a foreign
     * app whose track changes keep transitioning it above Airvia. The
     * re-rank (a back-to-back PAUSED→PLAYING publish in VolumeKeys)
     * creates that transition — but it must only run while a foreign
     * app is actually playing, otherwise it churns the session for no
     * reason. Three trigger signals, any one of which suffices:
     *  - the session watcher says a foreign session is PLAYING live
     *    (needs notification access — dead on balupton's Boox);
     *  - the AudioPlaybackCallback says some other app's media audio
     *    is playing (permission-free; Airvia plays nothing locally,
     *    so any media playback while casting is foreign);
     *  - the silencer guard re-zeroed a leaked key recently (direct,
     *    permission-free proof the keys are going to the phone).
     * At most one re-rank per [MIN_GAP_MS]; a leak counts for
     * [LEAK_WINDOW_MS] after it happens.
     *
     * Android-free so the JVM suites can pin the matrix for real.
     */
    object ReRanker {
        const val MIN_GAP_MS = 20_000L
        const val LEAK_WINDOW_MS = 30_000L

        /**
         * @param casting whether any cast session is live right now.
         * @param enabled the volumeReRank toggle (default ON).
         * @param nowMs current time, ms.
         * @param lastReRankMs time of the last re-rank, or null if none.
         * @param foreignSessionPlaying watcher signal, live.
         * @param foreignAudioPlaying playback-callback signal, live.
         * @param lastLeakMs time the silencer last re-zeroed a leak,
         *   or null if never.
         * @return reason string when a re-rank should happen now, or
         *   null when it should not.
         */
        fun shouldReRank(
            casting: Boolean,
            enabled: Boolean,
            nowMs: Long,
            lastReRankMs: Long?,
            foreignSessionPlaying: Boolean,
            foreignAudioPlaying: Boolean,
            lastLeakMs: Long?,
        ): String? {
            if (!casting) return null
            if (!enabled) return null
            if (lastReRankMs != null && nowMs - lastReRankMs < MIN_GAP_MS) {
                return null
            }
            if (foreignSessionPlaying) return "foreign session playing"
            if (foreignAudioPlaying) return "foreign audio playing"
            if (lastLeakMs != null && nowMs - lastLeakMs < LEAK_WINDOW_MS) {
                return "leaked key (silencer re-zeroed)"
            }
            return null
        }
    }
}
