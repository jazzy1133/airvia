package com.opus.airvia

/**
 * Per-speaker lip-sync trim (1.3.17, issue #8): a bipolar ±500 ms
 * offset applied to the sync mapping in both AirPlay stacks — the
 * mechanism CenturyPlay proved out (its per-speaker delay slider is
 * −500…+500 ms in 10 ms steps, persisted per speaker, applied live).
 *
 * Sign convention, matching the slider's plain meaning:
 *  - positive = this speaker's audio plays LATER (delay it);
 *  - negative = this speaker's audio plays EARLIER (pull it toward
 *    the video / the other speakers). Possible because the receiver
 *    buffers ~1.5–2 s: the sync packets tell it each frame's playout
 *    instant, so shifting that mapping earlier plays the same frames
 *    sooner, inside the buffer it already holds.
 *  - 0 = today's behaviour exactly (every offset below is 0).
 *
 * This is separate from the speaker-profile delay line
 * (SpeakerProfile.delayMs, 0…1000 ms of PCM silence prefix,
 * positive-only): the two stack if both are set. The profile delay
 * is untouched by this feature.
 *
 * Pure math only — the stacks read [clamp]ed values and add
 * [offsetNtp] / [offsetPtpNanos] to their sync timestamps.
 */
object LipSync {
    const val MIN_MS = -500
    const val MAX_MS = 500
    const val STEP_MS = 10

    /** Clamp a slider/persisted value into the supported range. */
    fun clamp(ms: Int): Int = ms.coerceIn(MIN_MS, MAX_MS)

    /**
     * Signed NTP fixed-point offset for [ms] (NTP timestamps are
     * 32.32 fixed point: 2^32 units per second). Added to the sync
     * epoch: positive delays playout, negative pulls it earlier.
     * Exact for the slider's 10 ms steps up to sub-microsecond
     * rounding; 0 ms → 0.
     */
    fun offsetNtp(ms: Int): Long =
        clamp(ms).toLong() * 4294967296L / 1000L

    /** Signed nanosecond offset for [ms] (PTP sync announcements). */
    fun offsetPtpNanos(ms: Int): Long = clamp(ms).toLong() * 1_000_000L
}
