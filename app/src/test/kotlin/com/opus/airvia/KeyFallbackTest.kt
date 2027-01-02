package com.opus.airvia

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the volume-key fallback decision logic (KeyFallback,
 * issue #5). The accessibility service must stay out of the way while
 * Android routes the keys to Airvia's own volume session, and take over
 * only once a key is seen to miss that session.
 */
class KeyFallbackTest {

    @Test
    fun interceptsOnlyAfterKeysMissTheSession() {
        val w = KeyFallback.PROBE_WINDOW_MS

        // Not casting: never touches keys.
        val idle = KeyFallback()
        assertTrue("idle passes keys", idle.onKeyDown(+1, 0) == KeyFallback.Decision.PASS)
        assertTrue("idle check is a no-op", idle.onCheck(10_000) == null)

        // Native routing works: key passes, provider callback confirms.
        val ok = KeyFallback()
        ok.onCastStart(rememberedLeak = false)
        assertTrue("probe mode passes first key", ok.onKeyDown(+1, 1_000) == KeyFallback.Decision.PASS)
        ok.onProviderCallback()
        assertTrue("routed: no leak at check", ok.onCheck(1_000 + w) == null)
        assertTrue("routed outcome", ok.outcome == KeyFallback.Outcome.ROUTED)
        assertTrue("still passing after routed", ok.onKeyDown(-1, 2_000) == KeyFallback.Decision.PASS)
        assertTrue("not intercepting", !ok.intercepting)

        // Leak: a single miss is not trusted (a slow callback looks the same);
        // the key stays passed. A second consecutive miss is a real leak ->
        // intercept from now on, compensating that key's presses (+1 +1).
        val leak = KeyFallback()
        leak.onCastStart(rememberedLeak = false)
        assertTrue("leak: first key passes", leak.onKeyDown(+1, 5_000) == KeyFallback.Decision.PASS)
        assertTrue("leak: check too early is no-op", leak.onCheck(5_000 + w - 1) == null)
        assertTrue("leak: first miss is not a verdict", leak.onCheck(5_000 + w) == null)
        assertTrue("leak: first miss keeps passing", !leak.intercepting)
        assertTrue("leak: first miss leaves outcome unknown", leak.outcome == KeyFallback.Outcome.UNKNOWN)
        assertTrue("leak: second key passes", leak.onKeyDown(+1, 6_000) == KeyFallback.Decision.PASS)
        assertTrue("leak: repeat inside window passes", leak.onKeyDown(+1, 6_100) == KeyFallback.Decision.PASS)
        val comp = leak.onCheck(6_000 + w)
        assertTrue("leak: second miss compensates both presses (got $comp)", comp == 2)
        assertTrue("leak outcome", leak.outcome == KeyFallback.Outcome.LEAKED)
        assertTrue("leak: now intercepting", leak.intercepting)
        assertTrue("leak: next key consumed", leak.onKeyDown(-1, 7_000) == KeyFallback.Decision.CONSUME)

        // A callback that arrives late (after the leak verdict) changes nothing.
        leak.onProviderCallback()
        assertTrue("late callback keeps intercepting", leak.intercepting)

        // A slow callback after a first miss proves routing works: the miss
        // is forgotten, so the next miss is again only a first miss.
        val slow = KeyFallback()
        slow.onCastStart(rememberedLeak = false)
        slow.onKeyDown(+1, 0)
        assertTrue("slow: first miss undecided", slow.onCheck(w) == null)
        slow.onProviderCallback()
        slow.onKeyDown(+1, 2_000)
        assertTrue("slow: miss after late callback is a first miss", slow.onCheck(2_000 + w) == null)
        assertTrue("slow: still not intercepting", !slow.intercepting)

        // A routed key between two misses also resets the count.
        val mixed = KeyFallback()
        mixed.onCastStart(rememberedLeak = false)
        mixed.onKeyDown(+1, 0)
        mixed.onCheck(w)
        mixed.onKeyDown(+1, 1_000)
        mixed.onProviderCallback()
        mixed.onKeyDown(+1, 2_000)
        assertTrue("mixed: miss after routed key is a first miss", mixed.onCheck(2_000 + w) == null)
        assertTrue("mixed: not intercepting", !mixed.intercepting)

        // Pure helpers used by the service glue.
        val day = 24L * 60 * 60 * 1000
        assertTrue("remembered: never seen", !KeyFallback.rememberedLeak(0L, 1_000L * day))
        assertTrue("remembered: recent leak", KeyFallback.rememberedLeak(100L * day, 101L * day))
        assertTrue("remembered: expired leak re-probes",
            !KeyFallback.rememberedLeak(100L * day, 100L * day + KeyFallback.LEAK_MEMORY_MS))
        assertTrue("compensation passes steps through", KeyFallback.compensation(3) == 3)
        assertTrue("compensation of 0 is 0", KeyFallback.compensation(0) == 0)

        // Remembered leak on this phone: intercept from the first key.
        val mem = KeyFallback()
        mem.onCastStart(rememberedLeak = true)
        assertTrue("remembered: first key consumed", mem.onKeyDown(+1, 0) == KeyFallback.Decision.CONSUME)

        // Cast stop resets everything; the next cast probes again.
        leak.onCastStop()
        assertTrue("stop: passes again", leak.onKeyDown(+1, 9_000) == KeyFallback.Decision.PASS)
        assertTrue("stop: not intercepting", !leak.intercepting)
        leak.onCastStart(rememberedLeak = false)
        assertTrue("next cast probes", leak.onKeyDown(+1, 10_000) == KeyFallback.Decision.PASS)

        // Opposite presses that cancel out still count as a leak, but
        // compensate zero steps.
        val zero = KeyFallback()
        zero.onCastStart(rememberedLeak = false)
        zero.onKeyDown(+1, 0)
        zero.onKeyDown(-1, 50)
        assertTrue("cancelling presses: first miss undecided", zero.onCheck(w) == null)
        zero.onKeyDown(+1, 1_000)
        zero.onKeyDown(-1, 1_050)
        assertTrue("cancelling presses compensate 0", zero.onCheck(1_000 + w) == 0)
        assertTrue("cancelling presses still intercept", zero.intercepting)
    }
}
