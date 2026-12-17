import com.opus.airvia.Audibility
import com.opus.airvia.LiveState
import com.opus.airvia.SpeakerStatus
import com.opus.airvia.StatusKind
import com.opus.airvia.StatusResolver

/** JVM self-tests for the per-speaker status resolver (user/dev mode UI). */
var failures = 0

fun check(name: String, cond: Boolean) {
    if (cond) println("PASS: $name") else {
        println("FAIL: $name")
        failures++
    }
}

fun main() {
    val failed = SpeakerStatus(StatusKind.FAILED, "x")
    fun r(l: LiveState, s: SpeakerStatus? = null, rec: Boolean = false, pin: Boolean = false) =
        StatusResolver.resolve(l, s, rec, pin)

    check("live streaming beats sticky failure", r(LiveState.STREAMING, failed).kind == StatusKind.CONNECTED)
    check("connecting", r(LiveState.CONNECTING).kind == StatusKind.CONNECTING)
    check("reconnecting", r(LiveState.NONE, rec = true).kind == StatusKind.RECONNECTING)
    check("sticky failure kept with detail",
        r(LiveState.NONE, failed).let { it.kind == StatusKind.FAILED && it.detail == "x" })
    check("pin prompt wins", r(LiveState.CONNECTING, pin = true).kind == StatusKind.NEEDS_PIN)
    check("idle", r(LiveState.NONE).kind == StatusKind.IDLE)
    check("consent sticky survives", r(LiveState.NONE, SpeakerStatus(StatusKind.CONSENT_DENIED)).kind == StatusKind.CONSENT_DENIED)
    check("classify PinRequired text",
        StatusResolver.classifyError("receiver requires PIN pairing (HTTP 470)") == StatusKind.NEEDS_PIN)
    check("classify WrongPin text",
        StatusResolver.classifyError("the receiver rejected that code — check it and try again") == StatusKind.NEEDS_PIN)
    check("classify refused", StatusResolver.classifyError("connection refused") == StatusKind.FAILED)
    check("classify null", StatusResolver.classifyError(null) == StatusKind.FAILED)
    check("classify: 'mapping' is not a PIN", StatusResolver.classifyError("mapping failed while stopping") == StatusKind.FAILED)
    check("classify: PIN unavailable is a plain failure",
        StatusResolver.classifyError("PIN pairing is unavailable (no identity provider)") == StatusKind.FAILED)
    check("audible just now", Audibility.isAudible(10_000L, 10_000L))
    check("audible within hold", Audibility.isAudible(12_900L, 10_000L))
    check("silent after hold", !Audibility.isAudible(13_001L, 10_000L))
    check("label consent", StatusResolver.userLabel(StatusKind.CONSENT_DENIED) == "Permission needed")
    check("label failed", StatusResolver.userLabel(StatusKind.FAILED) == "Couldn't connect")
    check("label idle empty", StatusResolver.userLabel(StatusKind.IDLE) == "")
    if (failures > 0) {
        println("$failures FAILED")
        System.exit(1)
    }
    println("ALL PASSED")
}
