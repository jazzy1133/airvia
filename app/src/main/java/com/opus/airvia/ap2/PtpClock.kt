package com.opus.airvia.ap2

/**
 * Monotonic wall clock for PTP timing (1.3.12, issue #12).
 *
 * Anchored to System.currentTimeMillis() once, then advanced with
 * System.nanoTime(), so PTP Sync/Follow_Up timestamps and the 0xD7
 * time-announcement field never jump when the phone adjusts its wall
 * clock mid-stream. The PTP master and the 0xD7 builder must share
 * this one clock (centuryplay NtpClock parity). Do NOT reuse
 * [Ap2AudioPackets.ntpNow]: it is NTP-format u64 and unanchored.
 */
object PtpClock {
    private val anchorWallNanos = System.currentTimeMillis() * 1_000_000L
    private val anchorNanos = System.nanoTime()

    /** Unix-epoch nanoseconds on the monotonic timeline. */
    fun nowNanos(): Long = anchorWallNanos + (System.nanoTime() - anchorNanos)
}
