package selftests.keyfallback

import com.opus.airvia.KeyFallback

/**
 * JVM self-tests for the volume-key fallback decision logic
 * (KeyFallback, issue #5). The accessibility service must stay out of
 * the way while Android routes the keys to Airvia's own volume session,
 * and take over only once a key is seen to miss that session.
 */
var failures = 0

fun check(name: String, cond: Boolean) {
    if (cond) println("PASS: $name") else {
        println("FAIL: $name")
        failures++
    }
}

fun main() {
    val w = KeyFallback.PROBE_WINDOW_MS

    // Not casting: never touches keys.
    val idle = KeyFallback()
    check("idle passes keys", idle.onKeyDown(+1, 0) == KeyFallback.Decision.PASS)
    check("idle check is a no-op", idle.onCheck(10_000) == null)

    // Native routing works: key passes, provider callback confirms.
    val ok = KeyFallback()
    ok.onCastStart(rememberedLeak = false)
    check("probe mode passes first key", ok.onKeyDown(+1, 1_000) == KeyFallback.Decision.PASS)
    ok.onProviderCallback()
    check("routed: no leak at check", ok.onCheck(1_000 + w) == null)
    check("routed outcome", ok.outcome == KeyFallback.Outcome.ROUTED)
    check("still passing after routed", ok.onKeyDown(-1, 2_000) == KeyFallback.Decision.PASS)
    check("not intercepting", !ok.intercepting)

    // Leak: a single miss is not trusted (a slow callback looks the same);
    // the key stays passed. A second consecutive miss is a real leak ->
    // intercept from now on, compensating that key's presses (+1 +1).
    val leak = KeyFallback()
    leak.onCastStart(rememberedLeak = false)
    check("leak: first key passes", leak.onKeyDown(+1, 5_000) == KeyFallback.Decision.PASS)
    check("leak: check too early is no-op", leak.onCheck(5_000 + w - 1) == null)
    check("leak: first miss is not a verdict", leak.onCheck(5_000 + w) == null)
    check("leak: first miss keeps passing", !leak.intercepting)
    check("leak: first miss leaves outcome unknown", leak.outcome == KeyFallback.Outcome.UNKNOWN)
    check("leak: second key passes", leak.onKeyDown(+1, 6_000) == KeyFallback.Decision.PASS)
    check("leak: repeat inside window passes", leak.onKeyDown(+1, 6_100) == KeyFallback.Decision.PASS)
    val comp = leak.onCheck(6_000 + w)
    check("leak: second miss compensates both presses (got $comp)", comp == 2)
    check("leak outcome", leak.outcome == KeyFallback.Outcome.LEAKED)
    check("leak: now intercepting", leak.intercepting)
    check("leak: next key consumed", leak.onKeyDown(-1, 7_000) == KeyFallback.Decision.CONSUME)

    // A callback that arrives late (after the leak verdict) changes nothing.
    leak.onProviderCallback()
    check("late callback keeps intercepting", leak.intercepting)

    // A slow callback after a first miss proves routing works: the miss
    // is forgotten, so the next miss is again only a first miss.
    val slow = KeyFallback()
    slow.onCastStart(rememberedLeak = false)
    slow.onKeyDown(+1, 0)
    check("slow: first miss undecided", slow.onCheck(w) == null)
    slow.onProviderCallback()
    slow.onKeyDown(+1, 2_000)
    check("slow: miss after late callback is a first miss", slow.onCheck(2_000 + w) == null)
    check("slow: still not intercepting", !slow.intercepting)

    // A routed key between two misses also resets the count.
    val mixed = KeyFallback()
    mixed.onCastStart(rememberedLeak = false)
    mixed.onKeyDown(+1, 0)
    mixed.onCheck(w)
    mixed.onKeyDown(+1, 1_000)
    mixed.onProviderCallback()
    mixed.onKeyDown(+1, 2_000)
    check("mixed: miss after routed key is a first miss", mixed.onCheck(2_000 + w) == null)
    check("mixed: not intercepting", !mixed.intercepting)

    // Pure helpers used by the service glue.
    val day = 24L * 60 * 60 * 1000
    check("remembered: never seen", !KeyFallback.rememberedLeak(0L, 1_000L * day))
    check("remembered: recent leak", KeyFallback.rememberedLeak(100L * day, 101L * day))
    check("remembered: expired leak re-probes",
        !KeyFallback.rememberedLeak(100L * day, 100L * day + KeyFallback.LEAK_MEMORY_MS))
    check("compensation passes steps through", KeyFallback.compensation(3) == 3)
    check("compensation of 0 is 0", KeyFallback.compensation(0) == 0)

    // Remembered leak on this phone: intercept from the first key.
    val mem = KeyFallback()
    mem.onCastStart(rememberedLeak = true)
    check("remembered: first key consumed", mem.onKeyDown(+1, 0) == KeyFallback.Decision.CONSUME)

    // Cast stop resets everything; the next cast probes again.
    leak.onCastStop()
    check("stop: passes again", leak.onKeyDown(+1, 9_000) == KeyFallback.Decision.PASS)
    check("stop: not intercepting", !leak.intercepting)
    leak.onCastStart(rememberedLeak = false)
    check("next cast probes", leak.onKeyDown(+1, 10_000) == KeyFallback.Decision.PASS)

    // Opposite presses that cancel out still count as a leak, but
    // compensate zero steps.
    val zero = KeyFallback()
    zero.onCastStart(rememberedLeak = false)
    zero.onKeyDown(+1, 0)
    zero.onKeyDown(-1, 50)
    check("cancelling presses: first miss undecided", zero.onCheck(w) == null)
    zero.onKeyDown(+1, 1_000)
    zero.onKeyDown(-1, 1_050)
    check("cancelling presses compensate 0", zero.onCheck(1_000 + w) == 0)
    check("cancelling presses still intercept", zero.intercepting)

    if (failures > 0) {
        println("$failures FAILURE(S)")
        throw AssertionError("$failures self-test check(s) failed")
    }
    println("ALL PASS")
}
