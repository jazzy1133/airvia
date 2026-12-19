package com.opus.airvia.cast

/**
 * Pure (Android-free) Cast session decision logic, extracted from
 * [CastIntegration] so the JVM test suite can prove it without the
 * Cast SDK (1.3.9, issue #9).
 *
 * Background (see docs/cast-session-research-138.md): the 1.3.8 log
 * proved that a half-started session poisons every later tap — the
 * session object exists and is `currentCastSession`, but its
 * `remoteMediaClient` is null forever, and every tap reuses it in
 * ~100 ms. The Cast SDK creates the media client if and only if the
 * receiver-application connection Task completes successfully, and
 * `getRemoteMediaClient()` is a plain field read with no state check.
 * So "session exists" is three cases, not one:
 *   - null → start fresh;
 *   - connected AND media client present → reuse;
 *   - anything else → end it and start fresh, never reuse.
 * Google's own sample (CastVideos) and Chromium's sender both gate
 * every use on `isConnected()` and treat a null client as "not ready",
 * never as a fatal throw.
 *
 * Route identity: MediaRouter route IDs are per-(provider,
 * descriptor), not per-device — one physical Cast device can appear
 * as two routes with different IDs (Stefan: both duplicate entries
 * say "Chromecast"). The stable key is `CastDevice.getDeviceId()`
 * (Outro already dedupes on it). Match at connect time by device ID
 * first, route ID second, friendly name third.
 */
object CastSessionLogic {

    /**
     * Per-fix kill switches for the 1.3.9 Cast fixes (issue #9).
     * All ON by default; backed by SharedPreferences on device (see
     * Prefs) and exposed as switches in the Tune tab so a failing
     * build can be bisected one flip at a time without a rebuild.
     * Bisect order if 1.3.9 still fails: standingDiscovery,
     * asyncInit, waitForClient, dedupeByDeviceId, endZombie LAST
     * (never ship with endZombie OFF — it is the only cleanup).
     * Logging (Fix 3) is unconditional and has no toggle.
     */
    data class Toggles(
        /** Fix 1: never reuse a non-connected session; end the zombie. */
        val endZombie: Boolean = true,
        /** Fix 2: wait for the media client after Started (≤5 s). */
        val waitForClient: Boolean = true,
        /** Fix 4: async CastContext init, awaited once, with a gate. */
        val asyncInit: Boolean = true,
        /** Fix 5: dedupe / match Cast routes by CastDevice.getDeviceId(). */
        val dedupeByDeviceId: Boolean = true,
        /** Fix 6: standing discovery callback for the service lifetime. */
        val standingDiscovery: Boolean = true,
        /** Fix 7: main-thread hops fail loudly on timeout. */
        val mainHopTimeout: Boolean = true,
    )

    /**
     * The reuse gate (Fix 1): a session may be reused only when it is
     * connected AND already has a media client. A merely existing
     * session (STARTING / CONNECTING / SUSPENDED, or client null) must
     * be ended, never returned to the caller.
     */
    fun isSessionReusable(isConnected: Boolean, hasMediaClient: Boolean): Boolean =
        isConnected && hasMediaClient

    /**
     * Dedupe key for a discovered Cast route (Fix 5): the stable
     * Cast device ID when known, the route ID otherwise (the 1.3.8
     * behaviour). Two routes for one device collapse to one entry.
     */
    fun dedupeKey(deviceId: String?, routeId: String?): String =
        deviceId?.takeIf { it.isNotBlank() } ?: routeId ?: ""

    /**
     * Match a live MediaRouter route to the tapped speaker (Fix 5):
     * device ID first, route ID second, friendly name third. A null
     * target field simply never matches that way; a route with no
     * CastDevice extras can still match by route ID or name.
     */
    fun matchesCastRoute(
        routeId: String?,
        deviceId: String?,
        friendlyName: String?,
        targetRouteId: String?,
        targetDeviceId: String?,
        targetName: String?,
    ): Boolean {
        if (!targetDeviceId.isNullOrBlank() && deviceId == targetDeviceId) return true
        if (!targetRouteId.isNullOrBlank() && routeId == targetRouteId) return true
        if (!targetName.isNullOrBlank() && friendlyName == targetName) return true
        return false
    }

    /** One-line session state for the stage logs (Fix 3). */
    fun describeSessionState(
        isConnected: Boolean,
        isConnecting: Boolean,
        isSuspended: Boolean,
        sessionId: String?,
    ): String =
        "connected=$isConnected connecting=$isConnecting " +
            "suspended=$isSuspended sessionId=${sessionId ?: "-"}"
}
