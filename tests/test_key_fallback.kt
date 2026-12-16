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
    ok.onProviderCallback(1_040)
    check("routed: no leak at check", ok.onCheck(1_000 + w) == null)
    check("routed outcome", ok.outcome == KeyFallback.Outcome.ROUTED)
    check("still passing after routed", ok.onKeyDown(-1, 2_000) == KeyFallback.Decision.PASS)
    check("not intercepting", !ok.intercepting)

    // Leak: no provider callback inside the window -> intercept from now
    // on, and compensate the presses that leaked (here +1 +1).
    val leak = KeyFallback()
    leak.onCastStart(rememberedLeak = false)
    check("leak: first key passes", leak.onKeyDown(+1, 5_000) == KeyFallback.Decision.PASS)
    check("leak: repeat inside window passes", leak.onKeyDown(+1, 5_100) == KeyFallback.Decision.PASS)
    check("leak: check too early is no-op", leak.onCheck(5_000 + w - 1) == null)
    val comp = leak.onCheck(5_000 + w)
    check("leak: compensates both presses (got $comp)", comp == 2)
    check("leak outcome", leak.outcome == KeyFallback.Outcome.LEAKED)
    check("leak: now intercepting", leak.intercepting)
    check("leak: next key consumed", leak.onKeyDown(-1, 6_000) == KeyFallback.Decision.CONSUME)

    // A callback that arrives late (after the leak verdict) changes nothing.
    leak.onProviderCallback(6_100)
    check("late callback keeps intercepting", leak.intercepting)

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
    check("cancelling presses compensate 0", zero.onCheck(w) == 0)
    check("cancelling presses still intercept", zero.intercepting)

    if (failures > 0) {
        println("$failures FAILURE(S)")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
