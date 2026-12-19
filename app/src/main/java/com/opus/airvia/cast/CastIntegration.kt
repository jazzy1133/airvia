package com.opus.airvia.cast

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.tasks.Task
import com.opus.airvia.CastEngine
import com.opus.airvia.LogBus
import com.opus.airvia.NowPlayingInfo
import com.opus.airvia.Prefs
import com.opus.airvia.Speaker
import com.opus.airvia.SpeakerKind
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Chromecast support via the official Cast SDK, feeding the receiver
 * Airvia's local HTTP WAV stream through the Default Media Receiver.
 *
 * This class is referenced ONLY reflectively (from CastService and
 * MainActivity): if the Cast SDK dependencies are ever dropped from the
 * build, the rest of the app compiles and runs unchanged and
 * Chromecast speakers simply never appear.
 *
 * Adapted from Outro's device-proven ChromecastTransport (MediaRouter
 * discovery, route-select + session latch, RemoteMediaClient LOAD);
 * the media is Airvia's endless live stream instead of a track URL.
 *
 * Runtime behavior on a real Chromecast is NOT verified from the build
 * VM (no device route); every entry point fails soft with a log line.
 *
 * 1.3.9 (issue #9) — see docs/cast-session-research-138.md. The 1.3.8
 * log proved a half-started session poisons every later tap: the
 * session object exists and is currentCastSession, but its
 * RemoteMediaClient is null forever (the client is created if and
 * only if the receiver-app connection Task succeeds), and every tap
 * reuses it in ~100 ms. So this file now treats "session exists" as
 * three cases — null (start fresh), connected WITH a client (reuse),
 * anything else (end it, never reuse) — gates every use on
 * isConnected(), dedupes routes by CastDevice.getDeviceId(), keeps
 * discovery registered for the service lifetime, inits CastContext
 * through the documented async form, and logs every connect stage
 * so the next failing log names the exact stall point. Each fix has
 * its own toggle (all ON by default; Tune tab) — see
 * 1.3.10 (issue #9): the async init in 1.3.9 called
 * getSharedInstance(Context, Executor) off the main thread — the
 * async form must be CALLED on main (javap: it starts with
 * Preconditions.checkMainThread()), so init failed at once and
 * every discovery poll was refused: no devices at all. The call
 * is now marshalled onto main with runOnMainSync; everything else
 * from 1.3.9 is unchanged.
 */
object CastIntegration {

    /**
     * Set once the Cast framework module turns out to be absent (phones
     * without Google Play services, e.g. LineageOS): discovery is polled
     * on a timer, and without this latch every poll re-threw and spammed
     * the log with a multi-line DynamiteModule stack message that reads
     * like a discovery failure even though AirPlay/DLNA are unaffected.
     */
    private val moduleMissing = AtomicBoolean(false)

    private fun isModuleMissing(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            val n = cur.javaClass.name
            if (n.contains("ModuleUnavailable") || n.contains("DynamiteModule")) return true
            cur = cur.cause
        }
        return false
    }

    /** Note a missing Cast module once; returns true when [t] is that case. */
    private fun noteModuleMissing(t: Throwable): Boolean {
        if (!isModuleMissing(t)) return false
        if (moduleMissing.compareAndSet(false, true)) {
            LogBus.log(
                "[cast] Chromecast unavailable on this phone (no Google Play " +
                    "services) — AirPlay, Sonos and DLNA are unaffected",
            )
        }
        return true
    }

    // --- Fix toggles (1.3.9) -----------------------------------------
    // Refreshed from Prefs at every entry point so a Tune-tab flip
    // takes effect on the next tap without restarting the app.
    @Volatile
    private var toggles = CastSessionLogic.Toggles()

    private fun refreshToggles(app: Context) {
        toggles = try {
            CastSessionLogic.Toggles(
                endZombie = Prefs.castFixEndZombie(app),
                waitForClient = Prefs.castFixWaitForClient(app),
                asyncInit = Prefs.castFixAsyncInit(app),
                dedupeByDeviceId = Prefs.castFixDedupeByDeviceId(app),
                standingDiscovery = Prefs.castFixStandingDiscovery(app),
                mainHopTimeout = Prefs.castFixMainHopTimeout(app),
            )
        } catch (_: Exception) {
            CastSessionLogic.Toggles()
        }
    }

    // --- Fix 4: async CastContext init --------------------------------
    // The sync getSharedInstance(Context) is deprecated: the documented
    // contract is the async form, the only one that can report a
    // module-load failure. Kicked once, awaited (bounded, background
    // threads only) before any session work.
    //
    // 1.3.10 (issue #9): the async form must be CALLED on the main
    // thread — javap on CastContext 21.4.0 shows
    // getSharedInstance(Context, Executor) starts with
    // Preconditions.checkMainThread(), before it wraps construction
    // in Tasks.call(executor, zzi). (The zzi Callable itself does not
    // check the thread, so the Task may complete on initExecutor.)
    // 1.3.9 called it from whichever background thread kicked init
    // first (the MainActivity scan thread usually wins the race over
    // the service's onCreate), so init failed at once with "Must be
    // called from the main thread", the failure latched, and every
    // discovery poll was refused — no Chromecast devices at all.
    // The call itself is therefore marshalled onto main here with
    // runOnMainSync; the returned Task still completes on
    // initExecutor and the readiness latch/gate are unchanged.
    private val initExecutor = Executors.newSingleThreadExecutor()
    private val initStarted = AtomicBoolean(false)
    private val initLatch = CountDownLatch(1)

    @Volatile
    private var castContextReady = false
    private val initFailure = AtomicReference<Throwable?>()

    /** Kick the async CastContext init once. Never blocks. */
    private fun ensureCastInit(app: Context) {
        if (!toggles.asyncInit) return
        if (!initStarted.compareAndSet(false, true)) return
        val main = Handler(Looper.getMainLooper())
        val taskRef = AtomicReference<Task<CastContext>?>()
        val callError = AtomicReference<Throwable?>()
        val ran = runOnMainSync(main, "asyncCastInit") {
            try {
                taskRef.set(CastContext.getSharedInstance(app, initExecutor))
            } catch (t: Throwable) {
                callError.set(t)
            }
        }
        if (!ran) {
            val t = IllegalStateException("main-thread hop timed out: asyncCastInit")
            initFailure.set(t)
            initLatch.countDown()
            LogBus.log("[cast] CastContext failed: ${t.message}")
            return
        }
        callError.get()?.let { t ->
            initFailure.set(t)
            initLatch.countDown()
            if (!noteModuleMissing(t)) {
                LogBus.log("[cast] CastContext failed: ${t.message}")
            }
            return
        }
        val task = taskRef.get()
        if (task == null) {
            val t = IllegalStateException("CastContext init failed (no Task)")
            initFailure.set(t)
            initLatch.countDown()
            LogBus.log("[cast] CastContext failed: ${t.message}")
            return
        }
        task.addOnCompleteListener { t ->
            if (t.isSuccessful) {
                castContextReady = true
                LogBus.log("[cast] CastContext ready")
            } else {
                val e = t.exception
                    ?: IllegalStateException("CastContext init failed")
                initFailure.set(e)
                if (!noteModuleMissing(e)) {
                    LogBus.log("[cast] CastContext failed: ${e.message}")
                }
            }
            initLatch.countDown()
        }
    }

    /**
     * Readiness gate (Fix 4): background threads ONLY — await the async
     * init (≤10 s) and fail with a distinct message when it failed or
     * timed out. Never call from the main thread.
     */
    private fun awaitCastReady() {
        if (!toggles.asyncInit) return
        if (!initLatch.await(10, TimeUnit.SECONDS)) {
            throw IllegalStateException("CastContext not ready (init timed out)")
        }
        initFailure.get()?.let { throw it }
        if (!castContextReady) {
            throw IllegalStateException("CastContext not ready")
        }
    }

    /** Entry point for CastService's reflection registration. */
    @JvmStatic
    fun starter(context: Context): ((Speaker, String) -> CastEngine.LiveSession?)? {
        val app = context.applicationContext
        refreshToggles(app)
        ensureCastInit(app)
        return try {
            // Fail fast here when Play services / Cast is unusable.
            // (With async init ON this just returns the cached
            // instance once init completes; the connect path gates
            // on the readiness latch instead.)
            CastContext.getSharedInstance(app)
            ({ speaker, streamUrl ->
                startSession(app, speaker, streamUrl)
            })
        } catch (t: Throwable) {
            if (!noteModuleMissing(t)) {
                LogBus.log("[cast] Cast SDK unavailable: ${t.message}")
            }
            null
        }
    }

    /** Entry point for MainActivity's reflection discovery. */
    @JvmStatic
    fun discover(context: Context): List<Speaker> {
        if (moduleMissing.get()) return emptyList()
        val app = context.applicationContext
        return try {
            discoverRoutes(app, 3500)
        } catch (t: Throwable) {
            if (!noteModuleMissing(t)) {
                LogBus.log("[cast] discovery failed: ${t.message}")
            }
            emptyList()
        }
    }

    // ------------------------------------------------------------------

    private fun discoverRoutes(app: Context, timeoutMs: Long): List<Speaker> {
        refreshToggles(app)
        ensureCastInit(app)
        // Runs on MainActivity's airvia-cast-scan thread (never main),
        // so the bounded readiness wait is safe here.
        awaitCastReady()
        val main = Handler(Looper.getMainLooper())
        // CastContext.getSharedInstance() (and the MediaRouter singleton)
        // are main-thread-only APIs — acquiring them on the scan thread
        // threw "Must be called from the main thread" and discovery
        // silently returned nothing. Acquire both on main, then run the
        // same callback-based scan as before.
        val selectorRef = AtomicReference<MediaRouteSelector?>()
        val routerRef = AtomicReference<MediaRouter?>()
        val acquireError = AtomicReference<Throwable?>()
        runOnMainSyncOrThrow(main, "acquireCast") {
            try {
                val castContext = CastContext.getSharedInstance(app)
                selectorRef.set(castContext.mergedSelector)
                routerRef.set(MediaRouter.getInstance(app))
            } catch (t: Throwable) {
                acquireError.set(t)
            }
        }
        acquireError.get()?.let { throw it }
        val selector = selectorRef.get()
            ?: throw IllegalStateException("Cast selector unavailable")
        val mediaRouter = routerRef.get()
            ?: throw IllegalStateException("MediaRouter unavailable")
        val found = linkedMapOf<String, Speaker>()
        val callback = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
                addRoute(route)
            }

            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {
                addRoute(route)
            }

            private fun addRoute(route: MediaRouter.RouteInfo) {
                try {
                    if (!route.isEnabled) return
                    val device = route.extras?.let {
                        CastDevice.getFromBundle(it)
                    } ?: return
                    val routeId = route.id ?: return
                    val deviceId = try {
                        device.deviceId
                    } catch (_: Exception) {
                        null
                    }
                    val name = route.name?.toString()?.takeIf { it.isNotBlank() }
                        ?: device.friendlyName ?: "Chromecast"
                    // Fix 5: dedupe by the stable Cast device id, not
                    // the per-(provider, descriptor) route id — one
                    // physical device can appear as two routes.
                    val key = if (toggles.dedupeByDeviceId) {
                        CastSessionLogic.dedupeKey(deviceId, routeId)
                    } else {
                        routeId
                    }
                    val sp = Speaker(name, "", 0).apply {
                        kind = SpeakerKind.CHROMECAST
                        castRouteId = routeId
                        castDeviceId = deviceId
                    }
                    if (found.putIfAbsent(key, sp) == null) {
                        LogBus.log(
                            "[cast] discovered '$name' " +
                                "deviceId=${deviceId ?: "-"} routeId=$routeId",
                        )
                    }
                } catch (_: Exception) {
                }
            }
        }
        runOnMainSyncOrThrow(main, "addScanCallback") {
            mediaRouter.addCallback(
                selector, callback,
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY,
            )
        }
        try {
            Thread.sleep(timeoutMs)
        } catch (_: InterruptedException) {
        } finally {
            runOnMainSync(main, "removeScanCallback") {
                try {
                    mediaRouter.removeCallback(callback)
                } catch (_: Exception) {
                }
            }
        }
        return found.values.toList()
    }

    private fun startSession(
        app: Context,
        speaker: Speaker,
        streamUrl: String,
    ): CastEngine.LiveSession? {
        return try {
            val session = ensureSession(app, speaker)
            val client = waitForMediaClient(app, session, speaker)
            val nowPlaying = com.opus.airvia.NowPlaying.current
            val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                putString(
                    MediaMetadata.KEY_TITLE,
                    nowPlaying?.title?.takeIf { it.isNotBlank() } ?: "Airvia — device audio",
                )
                nowPlaying?.artist?.takeIf { it.isNotBlank() }?.let {
                    putString(MediaMetadata.KEY_ARTIST, it)
                }
            }
            val mediaInfo = MediaInfo.Builder(streamUrl)
                .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
                .setContentType("audio/wav")
                .setMetadata(metadata)
                .build()
            val request = MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .build()
            val latch = CountDownLatch(1)
            val err = AtomicReference<Exception?>()
            Handler(Looper.getMainLooper()).post {
                try {
                    client.load(request).setResultCallback { result ->
                        try {
                            if (!result.status.isSuccess) {
                                err.set(
                                    IllegalStateException(
                                        "Load failed: ${result.status.statusCode}",
                                    ),
                                )
                            }
                        } catch (e: Exception) {
                            err.set(e)
                        } finally {
                            latch.countDown()
                        }
                    }
                } catch (e: Exception) {
                    err.set(e)
                    latch.countDown()
                }
            }
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw IllegalStateException("Timed out loading media")
            }
            err.get()?.let { throw it }
            LogBus.log("[cast] streaming to '${speaker.name}'")
            CastLiveSession(app)
        } catch (t: Throwable) {
            LogBus.log("[cast] start failed for '${speaker.name}': ${t.message}")
            null
        }
    }

    /**
     * Fix 2: after a session starts (or is reused), do not call LOAD
     * until remoteMediaClient is non-null. The client is normally
     * created in the same handler that precedes onSessionStarted, so
     * this is a safety net, not a new wait — it returns the instant
     * the client appears. If it never appears within 5 s, end the
     * zombie (Fix 1) so the next tap starts clean, and fail with a
     * distinct message — never the bare "No remote media client"
     * throw, which named no cause and left the zombie in place.
     */
    private fun waitForMediaClient(
        app: Context,
        session: CastSession,
        speaker: Speaker,
    ): RemoteMediaClient {
        val main = Handler(Looper.getMainLooper())
        val deadline = System.currentTimeMillis() + 5000
        while (true) {
            val clientRef = AtomicReference<RemoteMediaClient?>()
            // getRemoteMediaClient() checks the main thread (javap,
            // issue #9 round 2) — fetch it on main first.
            runOnMainSync(main, "readMediaClient") {
                try {
                    clientRef.set(session.remoteMediaClient)
                } catch (_: Exception) {
                }
            }
            val client = clientRef.get()
            if (client != null) {
                LogBus.log("[cast] media client ready for '${speaker.name}'")
                return client
            }
            if (!toggles.waitForClient) {
                throw IllegalStateException("No remote media client")
            }
            if (System.currentTimeMillis() >= deadline) {
                LogBus.log(
                    "[cast] media client never appeared after session start " +
                        "for '${speaker.name}'",
                )
                if (toggles.endZombie) {
                    try {
                        val smRef = AtomicReference<SessionManager?>()
                        val routerRef = AtomicReference<MediaRouter?>()
                        runOnMainSync(main, "acquireForCleanup") {
                            try {
                                val cc = CastContext.getSharedInstance(app)
                                smRef.set(cc.sessionManager)
                                routerRef.set(MediaRouter.getInstance(app))
                            } catch (_: Exception) {
                            }
                        }
                        val sm = smRef.get()
                        val router = routerRef.get()
                        if (sm != null && router != null) {
                            endStuckSession(main, sm, router, "media client never appeared")
                        }
                    } catch (_: Exception) {
                    }
                }
                throw IllegalStateException(
                    "No remote media client (waited 5 s after session start)",
                )
            }
            Thread.sleep(250)
        }
    }

    private class CastLiveSession(private val app: Context) : CastEngine.LiveSession {
        override fun setVolumePct(pct: Int) {
            // Called from the airvia-cast-* background thread (runChromecast);
            // CastContext.getSharedInstance() is main-thread-only, so
            // acquiring it here threw and the volume was silently never
            // sent (issue #9 follow-up). Do the whole thing on main.
            val main = Handler(Looper.getMainLooper())
            runOnMainSync(main, "volume") {
                try {
                    val session = CastContext.getSharedInstance(app)
                        .sessionManager.currentCastSession
                    session?.setVolume(pct.coerceIn(0, 100) / 100.0)
                } catch (e: Exception) {
                    // 1.3.9: a volume failure on a non-connected session
                    // used to be swallowed silently; log it so a
                    // zombie session is visible here too.
                    LogBus.log("[cast] volume failed: ${e.message}")
                }
            }
        }

        override fun setMetadata(info: NowPlayingInfo?) {
            // A metadata change would need a fresh LOAD (audible
            // restart of the stream); the title set at load stands.
        }

        override fun stop() {
            val main = Handler(Looper.getMainLooper())
            runOnMainSync(main, "stopSession") {
                try {
                    CastContext.getSharedInstance(app)
                        .sessionManager.endCurrentSession(true)
                } catch (_: Exception) {
                }
                try {
                    val router = MediaRouter.getInstance(app)
                    router.selectRoute(router.defaultRoute)
                } catch (_: Exception) {
                }
            }
        }
    }

    // --- Session-state reads (Fix 1 + Fix 3) --------------------------

    /**
     * Everything the connect path needs to know about the current
     * session, read on main in one hop (every getter here is
     * main-thread-checked). Null means the read itself failed (e.g.
     * the main hop timed out) — callers must treat that as "unknown",
     * never as "no session".
     */
    private class SessionSnapshot(
        val session: CastSession?,
        val isConnected: Boolean,
        val isConnecting: Boolean,
        val isSuspended: Boolean,
        val sessionId: String?,
        val hasClient: Boolean,
        /** ApplicationConnectionResult status code, or null when no result yet. */
        val connResultStatus: Int?,
    )

    private fun readSessionSnapshot(main: Handler, sm: SessionManager): SessionSnapshot? {
        val ref = AtomicReference<SessionSnapshot?>()
        runOnMainSync(main, "readSession") {
            val session = try {
                sm.currentCastSession
            } catch (_: Exception) {
                null
            }
            if (session == null) {
                ref.set(SessionSnapshot(null, false, false, false, null, false, null))
            } else {
                val connected = try {
                    session.isConnected
                } catch (_: Exception) {
                    false
                }
                val connecting = try {
                    session.isConnecting
                } catch (_: Exception) {
                    false
                }
                val suspended = try {
                    session.isSuspended
                } catch (_: Exception) {
                    false
                }
                val sid = try {
                    session.sessionId
                } catch (_: Exception) {
                    null
                }
                val hasClient = try {
                    session.remoteMediaClient != null
                } catch (_: Exception) {
                    false
                }
                // Distinguishes "launch never started" (null) from
                // "launch failed" (a status code) when a session
                // exists but its client is null.
                val connStatus = try {
                    session.applicationConnectionResult?.status?.statusCode
                } catch (_: Exception) {
                    null
                }
                ref.set(
                    SessionSnapshot(
                        session, connected, connecting, suspended, sid, hasClient, connStatus,
                    ),
                )
            }
        }
        return ref.get()
    }

    private fun describeSnapshot(snap: SessionSnapshot): String =
        CastSessionLogic.describeSessionState(
            snap.isConnected, snap.isConnecting, snap.isSuspended, snap.sessionId,
        ) + " hasClient=${snap.hasClient}" +
            " connResultStatus=${snap.connResultStatus ?: "-"}"

    /**
     * Fix 1: end a session that cannot be reused — endCurrentSession
     * + unselect the route, then poll until currentCastSession clears
     * (bounded 5 s). Returns true when the session is gone. Never
     * called for a connected session with a client. Whether
     * endCurrentSession clears a STARTING session is undocumented
     * (bytecode shows no client-side refusal; the Play-services side
     * is closed) — the poll + the distinct "could NOT be cleared"
     * line are the device probe for it.
     */
    private fun endStuckSession(
        main: Handler,
        sm: SessionManager,
        mediaRouter: MediaRouter,
        reason: String,
    ): Boolean {
        val before = readSessionSnapshot(main, sm)
        if (before?.session != null) {
            LogBus.log("[cast] ending stuck session ($reason): ${describeSnapshot(before)}")
        } else {
            LogBus.log("[cast] ending stuck session ($reason): state unreadable")
        }
        runOnMainSync(main, "endCurrentSession") {
            try {
                sm.endCurrentSession(true)
            } catch (e: Exception) {
                LogBus.log("[cast] endCurrentSession failed: ${e.message}")
            }
        }
        runOnMainSync(main, "selectDefaultRoute") {
            try {
                mediaRouter.selectRoute(mediaRouter.defaultRoute)
            } catch (_: Exception) {
            }
        }
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline) {
            try {
                val snap = readSessionSnapshot(main, sm)
                if (snap != null && snap.session == null) {
                    LogBus.log("[cast] stuck session cleared")
                    return true
                }
            } catch (_: Exception) {
                // A timed-out read hop is not evidence the session is
                // gone; keep polling until the deadline.
            }
            Thread.sleep(250)
        }
        LogBus.log("[cast] stuck session could NOT be cleared")
        return false
    }

    /** Select the route for [speaker] and wait for its session (Outro pattern). */
    private fun ensureSession(app: Context, speaker: Speaker): CastSession {
        refreshToggles(app)
        ensureCastInit(app)
        val main = Handler(Looper.getMainLooper())
        // CastContext.getSharedInstance() and MediaRouter.getInstance()
        // are main-thread-only — called from the airvia-cast-* background
        // thread they threw "Must be called from the main thread" and
        // every Chromecast connect failed (issue #9). Acquire both on
        // main first, same pattern as discoverRoutes() above.
        // Runs on the airvia-cast-* background thread, so the bounded
        // readiness wait is safe here.
        awaitCastReady()
        val castContextRef = AtomicReference<CastContext?>()
        val selectorRef = AtomicReference<MediaRouteSelector?>()
        val routerRef = AtomicReference<MediaRouter?>()
        val smRef = AtomicReference<SessionManager?>()
        val acquireError = AtomicReference<Throwable?>()
        runOnMainSyncOrThrow(main, "acquireCast") {
            try {
                val cc = CastContext.getSharedInstance(app)
                castContextRef.set(cc)
                selectorRef.set(cc.mergedSelector)
                routerRef.set(MediaRouter.getInstance(app))
                // getSessionManager() ALSO checks the main thread
                // (javap, issue #9 round 2) — the 1.3.6 fix missed it
                // and the same error came back one call later.
                smRef.set(cc.sessionManager)
            } catch (t: Throwable) {
                acquireError.set(t)
            }
        }
        acquireError.get()?.let { throw it }
        castContextRef.get()
            ?: throw IllegalStateException("Cast context unavailable")
        val mediaRouter = routerRef.get()
            ?: throw IllegalStateException("MediaRouter unavailable")
        val selector = selectorRef.get()
            ?: throw IllegalStateException("Cast selector unavailable")
        val sm = smRef.get()
            ?: throw IllegalStateException("Session manager unavailable")
        // Fix 1: "session exists" is three cases, not one. The 1.3.8
        // code returned currentCastSession unconditionally, so one
        // hung session poisoned every later tap on every device.
        val existing = readSessionSnapshot(main, sm)
        val existingSession = existing?.session
        if (existingSession != null && existing != null) {
            if (!toggles.endZombie) {
                // Bisect only: the 1.3.8 behaviour (reuse whatever
                // exists). Never ship with this OFF — it is the only
                // cleanup.
                return existingSession
            }
            if (CastSessionLogic.isSessionReusable(existing.isConnected, existing.hasClient)) {
                LogBus.log("[cast] reusing connected session: ${describeSnapshot(existing)}")
                return existingSession
            }
            LogBus.log(
                "[cast] existing session not reusable: ${describeSnapshot(existing)}",
            )
            endStuckSession(main, sm, mediaRouter, "not reusable at connect")
            // Fall through to a fresh start. If the zombie could not
            // be cleared, the fresh attempt below sees it again and
            // fails with a distinct message instead of looping on it.
        } else if (existing == null) {
            LogBus.log("[cast] session state unreadable — proceeding to fresh connect")
        }
        val routeId = speaker.castRouteId
            ?: throw IllegalStateException("Chromecast route unknown")
        // Issue #9, round 3: the stored routeId goes stale — MediaRouter
        // prunes routes once the discovery callback is removed, so by tap
        // time the route is gone from mediaRouter.routes (1.3.7 log:
        // "route gone" 127 ms after connect) and a stale RouteInfo
        // selects to nothing (second attempt: 20 s session timeout).
        // Re-discover at connect time and select a LIVE route; one
        // bounded retry if the first select never starts a session.
        var lastError: Throwable? = null
        repeat(2) { attempt ->
            try {
                return connectWithFreshRoute(main, mediaRouter, selector, sm, speaker, routeId)
            } catch (t: Throwable) {
                lastError = t
                LogBus.log("[cast] connect attempt ${attempt + 1} failed: ${t.message}")
            }
        }
        throw lastError ?: IllegalStateException("Couldn't start cast session")
    }

    /**
     * One connect attempt: register discovery, wait for a LIVE route
     * matching [speaker] (device id first, route id second, friendly
     * name third), select it, and wait for the session. All Cast/MediaRouter
     * calls run on main via runOnMainSync; the waits happen on the
     * caller's background thread.
     */
    private fun connectWithFreshRoute(
        main: Handler,
        mediaRouter: MediaRouter,
        selector: MediaRouteSelector,
        sm: SessionManager,
        speaker: Speaker,
        routeId: String,
    ): CastSession {
        // A previous attempt may have started the session after all —
        // but never reuse it blindly (Fix 1).
        val already = readSessionSnapshot(main, sm)
        val alreadySession = already?.session
        if (alreadySession != null && already != null) {
            if (!toggles.endZombie) {
                return alreadySession
            }
            if (CastSessionLogic.isSessionReusable(already.isConnected, already.hasClient)) {
                LogBus.log("[cast] reusing connected session (retry path)")
                return alreadySession
            }
            endStuckSession(main, sm, mediaRouter, "stale session at retry")
            val after = readSessionSnapshot(main, sm)
            if (after?.session != null) {
                throw IllegalStateException("stuck session could not be ended")
            }
        }
        val liveRouteRef = AtomicReference<MediaRouter.RouteInfo?>()
        val routeLatch = CountDownLatch(1)
        val scanCallback = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
                if (matchesCastRoute(route, speaker)) {
                    liveRouteRef.set(route)
                    routeLatch.countDown()
                }
            }

            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {
                if (matchesCastRoute(route, speaker)) {
                    liveRouteRef.set(route)
                    routeLatch.countDown()
                }
            }
        }
        runOnMainSyncOrThrow(main, "addScanCallback") {
            mediaRouter.addCallback(
                selector, scanCallback,
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY,
            )
        }
        LogBus.log(
            "[cast] connect-time discovery registered for '${speaker.name}' " +
                "deviceId=${speaker.castDeviceId ?: "-"} routeId=$routeId",
        )
        try {
            // Fast path: the route may still be listed from a recent scan.
            runOnMainSyncOrThrow(main, "readRoutes") {
                mediaRouter.routes.firstOrNull { matchesCastRoute(it, speaker) }
                    ?.let { liveRouteRef.set(it); routeLatch.countDown() }
            }
            if (!routeLatch.await(10, TimeUnit.SECONDS)) {
                throw IllegalStateException("Chromecast route gone")
            }
            val route = liveRouteRef.get()
                ?: throw IllegalStateException("Chromecast route gone")
            LogBus.log(
                "[cast] live route found for '${speaker.name}': " +
                    "routeId=${route.id ?: "-"}",
            )
            val sessionRef = AtomicReference<CastSession?>()
            val staleRef = AtomicBoolean(false)
            val startErrorRef = AtomicReference<Int?>(null)
            val latch = CountDownLatch(1)
            val listener = object : SessionManagerListener<CastSession> {
                override fun onSessionStarting(session: CastSession) {
                    LogBus.log("[cast] onSessionStarting sessionId=${session.sessionId}")
                }

                override fun onSessionStarted(session: CastSession, sessionId: String) {
                    // Chromium rule: ignore Started for a session that
                    // is no longer current (e.g. we ended it mid-start),
                    // and ignore a duplicate delivery for a session we
                    // already hold — the latch takes the first delivery
                    // of any kind, and a stale one must not win.
                    if (sm.currentCastSession !== session) {
                        LogBus.log(
                            "[cast] ignoring stale onSessionStarted " +
                                "(session no longer current)",
                        )
                        staleRef.set(true)
                        latch.countDown()
                        return
                    }
                    if (sessionRef.get() != null) {
                        LogBus.log("[cast] ignoring duplicate onSessionStarted")
                        return
                    }
                    LogBus.log("[cast] onSessionStarted sessionId=$sessionId")
                    sessionRef.set(session)
                    latch.countDown()
                }

                override fun onSessionStartFailed(session: CastSession, error: Int) {
                    LogBus.log("[cast] onSessionStartFailed error=$error")
                    startErrorRef.set(error)
                    latch.countDown()
                }

                override fun onSessionEnded(session: CastSession, error: Int) {
                    LogBus.log("[cast] onSessionEnded error=$error")
                }

                override fun onSessionEnding(session: CastSession) {}
                override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
                    if (sm.currentCastSession === session && sessionRef.get() == null) {
                        LogBus.log("[cast] onSessionResumed")
                        sessionRef.set(session)
                        latch.countDown()
                    }
                }

                override fun onSessionResumeFailed(session: CastSession, error: Int) {
                    LogBus.log("[cast] onSessionResumeFailed error=$error")
                    latch.countDown()
                }

                override fun onSessionResuming(session: CastSession, sessionId: String) {}
                override fun onSessionSuspended(session: CastSession, reason: Int) {
                    LogBus.log("[cast] onSessionSuspended reason=$reason")
                }
            }
            runOnMainSyncOrThrow(main, "addSessionListener") {
                sm.addSessionManagerListener(listener, CastSession::class.java)
            }
            try {
                runOnMainSyncOrThrow(main, "selectRoute") {
                    mediaRouter.selectRoute(route)
                    LogBus.log("[cast] selectRoute '${speaker.name}' routeId=${route.id ?: "-"}")
                }
                if (!latch.await(20, TimeUnit.SECONDS)) {
                    // Neither Started nor StartFailed fired: the
                    // app-connection Task never completed. Impose our
                    // own deadline AND clean up (Fix 1) — leaving a
                    // STARTING session behind is what poisoned every
                    // later tap in the 1.3.8 log.
                    LogBus.log(
                        "[cast] session wait timed out " +
                            "(no Started/Failed in 20 s)",
                    )
                    if (toggles.endZombie) {
                        endStuckSession(main, sm, mediaRouter, "connect timeout")
                    }
                    throw IllegalStateException("Timed out connecting to ${speaker.name}")
                }
                if (staleRef.get()) {
                    throw IllegalStateException("Session started but was no longer current")
                }
                val started = sessionRef.get()
                if (started == null) {
                    val err = startErrorRef.get()
                    throw IllegalStateException(
                        if (err != null) "Cast session failed to start (error=$err)"
                        else "Couldn't start cast session",
                    )
                }
                return started
            } finally {
                runOnMainSync(main, "removeSessionListener") {
                    try {
                        sm.removeSessionManagerListener(listener, CastSession::class.java)
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            runOnMainSync(main, "removeScanCallback") {
                try {
                    mediaRouter.removeCallback(scanCallback)
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Match a live MediaRouter route to the tapped speaker (Fix 5):
     * the Cast device id first, the stored route id second, the
     * friendly name third (route ids change across discovery cycles;
     * the device id does not).
     */
    private fun matchesCastRoute(
        route: MediaRouter.RouteInfo,
        speaker: Speaker,
    ): Boolean {
        return try {
            val device = route.extras?.let { CastDevice.getFromBundle(it) }
            val deviceId = try {
                device?.deviceId
            } catch (_: Exception) {
                null
            }
            CastSessionLogic.matchesCastRoute(
                route.id, deviceId, device?.friendlyName,
                speaker.castRouteId, speaker.castDeviceId, speaker.name,
            )
        } catch (_: Exception) {
            false
        }
    }

    // --- Fix 6: standing discovery ------------------------------------
    // The framework's own discovery follows the Activity lifecycle,
    // but Airvia connects from a foreground Service while MainActivity
    // may be paused — so routes exist only while OUR callback is
    // registered (MediaRouter withdraws a provider's routes when the
    // last discovery callback goes away). Keep one callback registered
    // for the service lifetime; the 3.5 s polls and the connect-time
    // re-discovery stay as the other layers. Passive REQUEST_DISCOVERY
    // only — no active scan, no FORCE_DISCOVERY by default.
    private val standingCallback = object : MediaRouter.Callback() {
        private val seenDevices = Collections.synchronizedSet(HashSet<String>())
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
            try {
                val device = route.extras?.let { CastDevice.getFromBundle(it) } ?: return
                val id = try {
                    device.deviceId
                } catch (_: Exception) {
                    null
                } ?: route.id ?: return
                if (seenDevices.add(id)) {
                    LogBus.log(
                        "[cast] standing discovery: '${device.friendlyName}' deviceId=$id",
                    )
                }
            } catch (_: Exception) {
            }
        }

        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {}
    }
    private val standingActive = AtomicBoolean(false)
    private var standingRouter: MediaRouter? = null

    /** Entry point for CastService's reflection registration. */
    @JvmStatic
    fun startStandingDiscovery(context: Context) {
        val app = context.applicationContext
        refreshToggles(app)
        if (!toggles.standingDiscovery) {
            LogBus.log("[cast] standing discovery OFF (toggle)")
            return
        }
        if (!standingActive.compareAndSet(false, true)) return
        ensureCastInit(app)
        // Runs on a daemon thread: the readiness wait must never
        // block the main thread (CastService calls this from
        // setupPipeline, which runs on main).
        thread(name = "airvia-cast-standing", isDaemon = true) {
            try {
                awaitCastReady()
                val main = Handler(Looper.getMainLooper())
                val selectorRef = AtomicReference<MediaRouteSelector?>()
                val routerRef = AtomicReference<MediaRouter?>()
                runOnMainSync(main, "standingAcquire") {
                    try {
                        val cc = CastContext.getSharedInstance(app)
                        selectorRef.set(cc.mergedSelector)
                        routerRef.set(MediaRouter.getInstance(app))
                    } catch (t: Throwable) {
                        LogBus.log(
                            "[cast] standing discovery acquire failed: ${t.message}",
                        )
                    }
                }
                val selector = selectorRef.get()
                val router = routerRef.get()
                if (selector == null || router == null) {
                    standingActive.set(false)
                    return@thread
                }
                standingRouter = router
                runOnMainSync(main, "standingAddCallback") {
                    router.addCallback(
                        selector, standingCallback,
                        MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY,
                    )
                }
                LogBus.log("[cast] standing discovery registered")
            } catch (t: Throwable) {
                standingActive.set(false)
                if (!noteModuleMissing(t)) {
                    LogBus.log("[cast] standing discovery failed: ${t.message}")
                }
            }
        }
    }

    /** Entry point for CastService's reflection teardown. */
    @JvmStatic
    fun stopStandingDiscovery() {
        if (!standingActive.compareAndSet(true, false)) return
        val router = standingRouter ?: return
        val main = Handler(Looper.getMainLooper())
        runOnMainSync(main, "standingRemoveCallback") {
            try {
                router.removeCallback(standingCallback)
            } catch (_: Exception) {
            }
        }
        standingRouter = null
        LogBus.log("[cast] standing discovery removed")
    }

    // --- Fix 7: main-thread hops --------------------------------------
    /**
     * Run [action] on the main thread and wait (10 s bound — the
     * listener/select hops need more than the old 5 s on slow phones).
     * Returns true when the action ran. On timeout it logs the hop's
     * name and returns false; the old code silently let the caller
     * proceed as if the action had run, so a skipped
     * addSessionManagerListener followed by selectRoute could produce
     * a 20 s timeout with a session that did start.
     */
    private fun runOnMainSync(main: Handler, name: String, action: () -> Unit): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
            return true
        }
        val latch = CountDownLatch(1)
        main.post {
            try {
                action()
            } finally {
                latch.countDown()
            }
        }
        val ran = latch.await(10, TimeUnit.SECONDS)
        if (!ran) {
            LogBus.log("[cast] main-thread hop timed out: $name")
        }
        return ran
    }

    /**
     * Must-run variant: when the main-hop-timeout fix is ON, a timed-out
     * hop throws with its name instead of letting the caller proceed.
     * Callers that can tolerate a late action (listener/callback
     * removal in finally blocks) use the best-effort [runOnMainSync]
     * and ignore the return value.
     */
    private fun runOnMainSyncOrThrow(main: Handler, name: String, action: () -> Unit) {
        val ran = runOnMainSync(main, name, action)
        if (!ran && toggles.mainHopTimeout) {
            throw IllegalStateException("main-thread hop timed out: $name")
        }
    }
}
