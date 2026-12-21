package com.opus.airvia

/**
 * Pure decision logic: is a pause/stop that reached Airvia's volume
 * session the user's, or the system's single-active-session arbitration?
 *
 * Airvia publishes a CONNECTING "airvia-cast-volume" session so the volume
 * keys control the speaker. HyperOS/MIUI lets only one media session play
 * at a time: when another app starts (or resumes) playback, SystemUI sends
 * `pause` to the other session. Treating that as "stop casting" made the
 * cast die the moment the user pressed Play in their music app, which then
 * got paused again (Yandex Music, Dec 2026).
 *
 * The caller of a session callback is not reliably identifiable (SystemUI
 * relays both its own arbitration and the user's taps), so decide by
 * context: a pause that lands while another app's media is playing, or
 * right after it started, is arbitration. An explicit stop goes through
 * the notification/UI actions, which do not use this path.
 *
 * Android-free so the JVM suites can pin the matrix.
 */
object PausePolicy {

    /** How long after foreign playback starts a pause still counts as
     *  the system's reaction to it. */
    const val FOREIGN_START_WINDOW_MS = 3_000L

    /**
     * @param foreignPlaying another app's media playback is active now
     * @param foreignStartedAtMs uptime of the last inactive->active edge
     *  of foreign playback, or null if none was seen this cast
     * @param nowMs current uptime
     */
    fun isSystemArbitration(
        foreignPlaying: Boolean,
        foreignStartedAtMs: Long?,
        nowMs: Long,
    ): Boolean {
        if (foreignPlaying) return true
        val started = foreignStartedAtMs ?: return false
        val age = nowMs - started
        return age in 0..FOREIGN_START_WINDOW_MS
    }

    /** A system reacts to our publish within a few ms (seen: 15-30 ms). */
    const val PUBLISH_REACTION_WINDOW_MS = 250L

    /**
     * Did another app's playback stop because of our last session-state
     * publish? True when it was playing at that publish and went quiet
     * within [PUBLISH_REACTION_WINDOW_MS].
     */
    fun pausedByPublish(
        foreignPlayingAtPublish: Boolean,
        publishedAtMs: Long,
        stoppedAtMs: Long,
    ): Boolean {
        if (!foreignPlayingAtPublish || publishedAtMs < 0) return false
        val dt = stoppedAtMs - publishedAtMs
        return dt in 0..PUBLISH_REACTION_WINDOW_MS
    }
}
