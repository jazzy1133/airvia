package selftests.pausepolicy

import com.opus.airvia.PausePolicy

/**
 * JVM self-tests for PausePolicy: a pause/stop on the volume session that
 * is the system's single-active-session arbitration (another app started
 * playing) must not stop the cast; a pause with nothing else playing must.
 */
var failures = 0

fun check(name: String, cond: Boolean) {
    if (cond) println("PASS: $name") else {
        println("FAIL: $name")
        failures++
    }
}

fun main() {
    val w = PausePolicy.FOREIGN_START_WINDOW_MS

    check("nothing else playing, never seen: user pause stops",
        !PausePolicy.isSystemArbitration(false, null, 10_000))
    check("foreign playing now: pause is arbitration",
        PausePolicy.isSystemArbitration(true, 9_000, 10_000))
    check("foreign playing now, start time unknown: still arbitration",
        PausePolicy.isSystemArbitration(true, null, 10_000))
    check("foreign just stopped inside window: still arbitration",
        PausePolicy.isSystemArbitration(false, 10_000 - w + 1, 10_000))
    check("window edge inclusive",
        PausePolicy.isSystemArbitration(false, 10_000 - w, 10_000))
    check("foreign started long ago and is quiet: user pause stops",
        !PausePolicy.isSystemArbitration(false, 10_000 - w - 1, 10_000))
    check("clock went backwards: not arbitration",
        !PausePolicy.isSystemArbitration(false, 20_000, 10_000))

    val r = PausePolicy.PUBLISH_REACTION_WINDOW_MS
    check("publish over foreign, foreign quiet 20 ms later: caused by publish",
        PausePolicy.pausedByPublish(true, 1_000, 1_020))
    check("reaction window edge inclusive",
        PausePolicy.pausedByPublish(true, 1_000, 1_000 + r))
    check("foreign quiet well after publish: user pause, not ours",
        !PausePolicy.pausedByPublish(true, 1_000, 1_000 + r + 1))
    check("published while nothing else played: cannot be the cause",
        !PausePolicy.pausedByPublish(false, 1_000, 1_020))
    check("never published: cannot be the cause",
        !PausePolicy.pausedByPublish(true, -1, 1_020))
    check("stop before publish: not caused by it",
        !PausePolicy.pausedByPublish(true, 1_000, 990))

    if (failures > 0) {
        println("$failures FAILURE(S)")
        throw AssertionError("$failures self-test check(s) failed")
    }
    println("ALL PASS")
}
