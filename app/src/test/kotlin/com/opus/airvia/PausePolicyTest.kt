package com.opus.airvia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for PausePolicy: a pause/stop on the volume session that
 * is the system's single-active-session arbitration (another app started
 * playing) must not stop the cast; a pause with nothing else playing must.
 */
class PausePolicyTest {

    @Test
    fun userPauseVersusSystemArbitration() {
        val w = PausePolicy.FOREIGN_START_WINDOW_MS

        assertFalse("nothing else playing, never seen: user pause stops", PausePolicy.isSystemArbitration(false, null, 10_000))
        assertTrue("foreign playing now: pause is arbitration", PausePolicy.isSystemArbitration(true, 9_000, 10_000))
        assertTrue("foreign playing now, start time unknown: still arbitration", PausePolicy.isSystemArbitration(true, null, 10_000))
        assertTrue("foreign just stopped inside window: still arbitration", PausePolicy.isSystemArbitration(false, 10_000 - w + 1, 10_000))
        assertTrue("window edge inclusive", PausePolicy.isSystemArbitration(false, 10_000 - w, 10_000))
        assertFalse("foreign started long ago and is quiet: user pause stops", PausePolicy.isSystemArbitration(false, 10_000 - w - 1, 10_000))
        assertFalse("clock went backwards: not arbitration", PausePolicy.isSystemArbitration(false, 20_000, 10_000))
    }

    @Test
    fun pauseCausedByOurOwnPublish() {
        val r = PausePolicy.PUBLISH_REACTION_WINDOW_MS
        assertTrue("publish over foreign, foreign quiet 20 ms later: caused by publish", PausePolicy.pausedByPublish(true, 1_000, 1_020))
        assertTrue("reaction window edge inclusive", PausePolicy.pausedByPublish(true, 1_000, 1_000 + r))
        assertFalse("foreign quiet well after publish: user pause, not ours", PausePolicy.pausedByPublish(true, 1_000, 1_000 + r + 1))
        assertFalse("published while nothing else played: cannot be the cause", PausePolicy.pausedByPublish(false, 1_000, 1_020))
        assertFalse("never published: cannot be the cause", PausePolicy.pausedByPublish(true, -1, 1_020))
        assertFalse("stop before publish: not caused by it", PausePolicy.pausedByPublish(true, 1_000, 990))
    }
}
