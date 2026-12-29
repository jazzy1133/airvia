package com.opus.airvia

/** What a speaker card tells the user about the speaker right now. */
enum class StatusKind {
    IDLE, CONNECTING, CONNECTED, RECONNECTING, NEEDS_PIN, CONSENT_DENIED, FAILED,
}

/** Engine-independent view of a live session's state. */
enum class LiveState { NONE, CONNECTING, STREAMING, ERROR }

/** [detail] is the raw reason (shown in developer mode only). */
data class SpeakerStatus(val kind: StatusKind, val detail: String? = null)

/** Is the captured audio currently audible? Short hold so the gap
 *  between two songs doesn't flicker the UI. */
object Audibility {
    const val HOLD_MS = 3_000L

    fun isAudible(nowMs: Long, lastAudibleMs: Long): Boolean =
        nowMs - lastAudibleMs <= HOLD_MS
}

/**
 * Pure status decisions (no Android imports, JVM-testable). The engine
 * remembers the last failure per speaker after its session is gone;
 * this merges that with the live state into one [SpeakerStatus].
 */
object StatusResolver {
    fun resolve(
        live: LiveState,
        sticky: SpeakerStatus?,
        reconnecting: Boolean,
        pinPrompt: Boolean,
    ): SpeakerStatus = when {
        pinPrompt -> SpeakerStatus(StatusKind.NEEDS_PIN)
        live == LiveState.STREAMING -> SpeakerStatus(StatusKind.CONNECTED)
        live == LiveState.CONNECTING -> SpeakerStatus(StatusKind.CONNECTING)
        reconnecting -> SpeakerStatus(StatusKind.RECONNECTING)
        sticky != null -> sticky
        else -> SpeakerStatus(StatusKind.IDLE)
    }

    private val pinWord = Regex("\\bpin\\b")

    /** Fallback text classifier for errors that carry no pairing type:
     *  the word "PIN" (not "mapping"/"stopping") or a rejected code means
     *  the user can fix it with a PIN; "unavailable" never can. */
    fun classifyError(message: String?): StatusKind {
        val m = message?.lowercase() ?: return StatusKind.FAILED
        if ("unavailable" in m) return StatusKind.FAILED
        return if (pinWord.containsMatchIn(m) || "rejected that code" in m) StatusKind.NEEDS_PIN
        else StatusKind.FAILED
    }

    fun userLabel(kind: StatusKind): String = when (kind) {
        StatusKind.IDLE -> ""
        StatusKind.CONNECTING -> "Connecting…"
        StatusKind.CONNECTED -> "Connected"
        StatusKind.RECONNECTING -> "Reconnecting…"
        StatusKind.NEEDS_PIN -> "Needs PIN"
        StatusKind.CONSENT_DENIED -> "Permission needed"
        StatusKind.FAILED -> "Couldn't connect"
    }

    fun userHint(kind: StatusKind): String? = when (kind) {
        StatusKind.CONSENT_DENIED -> "Allow audio capture to cast. Tap to retry."
        StatusKind.NEEDS_PIN -> "Enter the PIN shown by the speaker."
        StatusKind.FAILED -> "Check the speaker is on and on the same Wi-Fi."
        else -> null
    }
}
