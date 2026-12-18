package com.opus.airvia

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Routes the hardware volume buttons to the casting speaker from
 * anywhere (lock screen, other apps, screen off) while a cast session
 * is active.
 *
 * Android sends volume keys to the active media session whose playback
 * is "remote" ([MediaSession.setPlaybackToRemote] with a
 * [VolumeProvider]). Airvia's playback lives in a foreground service,
 * so while casting we activate this small dedicated session with an
 * absolute VolumeProvider (0..100) whose callbacks feed [CastEngine]'s
 * volume. Inactive whenever nothing is casting, so the buttons control
 * the phone again as soon as the cast stops. (Same mechanism Outro
 * uses.)
 */
object VolumeKeys {
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var session: MediaSession? = null

    @Volatile
    private var provider: VolumeProvider? = null

    /** Set by [VolumeKeyService]: told whenever a volume key (or the
     *  system slider) reached our VolumeProvider, i.e. the primary
     *  path worked. Main thread. */
    @Volatile
    var providerListener: (() -> Unit)? = null

    /** Bumped on every cast start, so the key service can tell one
     *  cast from the next. */
    @Volatile
    var castEpoch: Int = 0
        private set

    /** Set by CastService: media-button stop/pause lands here. */
    @Volatile
    var stopHandler: (() -> Unit)? = null

    fun init(context: Context) {
        if (session != null) return
        val app = context.applicationContext
        appContext = app
        // 1.3.15: permission-free foreign-playback probe (round-3
        // research §3.2) — AOSP's getActivePlaybackConfigurations()
        // needs no permission; Airvia plays nothing locally, so any
        // active media-usage playback while casting is foreign. The
        // probe degrades to "no signal" if the platform ever throws.
        registerAudioProbe(app)
        // Called on the main thread from CastService.setupPipeline:
        // create synchronously so the session token is available for
        // the notification's MediaStyle immediately (1.3.14). Off-main
        // callers still defer to the main thread as before.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            createSession(app)
        } else {
            main.post {
                if (session != null) return@post
                createSession(app)
            }
        }
    }

    /** The session token for the cast notification's MediaStyle
     *  (1.3.14). Null until [init] has created the session. */
    fun sessionToken(): MediaSession.Token? = try {
        session?.sessionToken
    } catch (_: Exception) {
        null
    }

    /** Build the volume session + provider. Main thread only. */
    private fun createSession(app: Context) {
        val vp = object : VolumeProvider(
            VolumeProvider.VOLUME_CONTROL_ABSOLUTE,
            100,
            CastEngine.volumePct,
        ) {
            override fun onSetVolumeTo(volume: Int) {
                // Not a key: a slider (or another caller) must not count
                // as proof that the hardware keys reach this session.
                CastEngine.setAllVolumes(volume)
                val current = volume.coerceIn(0, 100)
                setCurrentVolume(current)
                LogBus.log(
                    "[volume] onSetVolumeTo $volume -> setAllVolumes; " +
                        "setCurrentVolume($current)",
                )
            }

            override fun onAdjustVolume(direction: Int) {
                if (direction != 0) {
                    providerListener?.invoke()
                    CastEngine.stepAllVolumes(direction * 5)
                    val current = CastEngine.volumePct
                    setCurrentVolume(current)
                    LogBus.log(
                        "[volume] onAdjustVolume direction=$direction -> " +
                            "stepAllVolumes(${direction * 5}); " +
                            "setCurrentVolume($current)",
                    )
                }
            }
        }
        val s = MediaSession(app, "airvia-cast-volume")
        @Suppress("DEPRECATION")
        s.setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS,
        )
        s.setCallback(object : MediaSession.Callback() {
            override fun onPause() = handleTransportStop("pause")

            override fun onStop() = handleTransportStop("stop")
        })
        provider = vp
        session = s
    }

    /**
     * Manual re-claim (1.3.2, issue #5): replace the volume session
     * with a FRESH registration — same provider callbacks, same
     * volume — without touching the stream. A fresh registration
     * resets the session's creation recency, the strongest claim an
     * app can make short of being the foreground app; the heartbeat
     * then keeps it fresh. This is the stop-restart dance minus the
     * restart. No-op when nothing is casting.
     */
    fun retake() {
        if (!casting) return
        main.post {
            if (!casting) return@post
            val appSession = session
            try {
                appSession?.isActive = false
            } catch (_: Exception) {
            }
            try {
                appSession?.release()
            } catch (_: Exception) {
            }
            // createSession needs an application Context; recover it
            // from the old session's context via the stored app ref.
            val app = appContext ?: return@post
            createSession(app)
            assertRemote()
            LogBus.log("[volume] volume control re-taken (fresh session)")
        }
    }

    /** Application context kept for [retake]; set by [init]. */
    @Volatile
    private var appContext: Context? = null

    /**
     * Pause/stop on the volume session. The system also sends these when
     * another app starts playing (single-active-session arbitration), and
     * that must not end the cast; see [PausePolicy].
     */
    private fun handleTransportStop(what: String) {
        val now = android.os.SystemClock.uptimeMillis()
        val from = try {
            session?.currentControllerInfo?.packageName
        } catch (_: Exception) {
            null
        }
        if (PausePolicy.isSystemArbitration(foreignAudioPlaying, foreignStartedAtMs, now)) {
            LogBus.log(
                "[volume] ignored $what from ${from ?: "?"} " +
                    "(another app is playing; not a stop request)",
            )
            return
        }
        LogBus.log("[volume] $what from ${from ?: "?"} -> stopping cast")
        stopHandler?.invoke()
    }

    /** Uptime of the last inactive->active edge of foreign audio, or null. */
    @Volatile
    private var foreignStartedAtMs: Long? = null

    /**
     * Foreign-audio probe (1.3.15, round-3 research §3.2): true while
     * some other app's media audio is playing. The public
     * AudioPlaybackConfiguration exposes no UID, so this is "some
     * media playback is active" — while casting that can only be
     * foreign, because Airvia itself plays nothing locally.
     */
    @Volatile
    private var foreignAudioPlaying = false

    private var audioProbeRegistered = false

    private val audioProbe = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(
            configs: MutableList<AudioPlaybackConfiguration>,
        ) {
            updateForeignAudio(configs)
        }
    }

    private fun registerAudioProbe(app: Context) {
        if (audioProbeRegistered) return
        audioProbeRegistered = true
        try {
            val am = app.getSystemService(AudioManager::class.java) ?: return
            am.registerAudioPlaybackCallback(audioProbe, main)
            // Seed the state: a cast started while music is already
            // playing must not wait for the next playback change.
            updateForeignAudio(am.activePlaybackConfigurations)
        } catch (_: Exception) {
            LogBus.log("[volume] audio playback probe unavailable")
        }
    }

    private fun updateForeignAudio(
        configs: List<AudioPlaybackConfiguration>,
    ) {
        val playing = try {
            configs.any {
                when (it.audioAttributes?.usage) {
                    AudioAttributes.USAGE_MEDIA,
                    AudioAttributes.USAGE_GAME,
                    AudioAttributes.USAGE_UNKNOWN,
                    -> true
                    else -> false
                }
            }
        } catch (_: Exception) {
            false
        }
        if (playing != foreignAudioPlaying) {
            foreignAudioPlaying = playing
            if (playing) foreignStartedAtMs = android.os.SystemClock.uptimeMillis()
            if (!playing && casting &&
                PausePolicy.pausedByPublish(
                    publishedOverForeign, lastPublishAtMs,
                    SystemClock.uptimeMillis(),
                )
            ) {
                if (!publishBackedOff) {
                    publishBackedOff = true
                    LogBus.log(
                        "[volume] other app stopped " +
                            "${SystemClock.uptimeMillis() - lastPublishAtMs} ms " +
                            "after our session state publish: this system " +
                            "pauses other players on it; will not publish " +
                            "while another app plays",
                    )
                }
            }
            if (!playing && casting) {
                // Other app went quiet: claim the keys now, not at the
                // next heartbeat.
                main.post { assertRemote() }
            }
            LogBus.log(
                if (playing) "[volume] foreign audio playback active"
                else "[volume] foreign audio playback inactive",
            )
        }
    }

    /**
     * Publish the session's "active" state. This is CONNECTING, not
     * PLAYING (see [publishActive]): Android's session ranking treats
     * both identically, but HyperOS/MIUI pauses another app's playback
     * whenever a session publishes PLAYING. Measured on a Xiaomi 13 /
     * HyperOS 3: PLAYING paused Yandex Music on every publish (cast start,
     * each 4 s heartbeat, each re-rank); CONNECTING and BUFFERING never did.
     *
     * Safety net for OEMs that react to any active state: if a publish is
     * seen to stop another app's playback ([PausePolicy.pausedByPublish]),
     * stop publishing while another app plays and publish again once it is
     * quiet. That is the old behaviour, so only affected devices pay for it.
     */
    private fun publishActiveUnlessBackedOff(s: MediaSession, tag: String): Boolean {
        if (publishBackedOff && foreignAudioPlaying) {
            if (!playingHeld) {
                playingHeld = true
                LogBus.log(
                    "[volume] holding session state ($tag): publishing it " +
                        "paused the other app earlier in this cast",
                )
            }
            return false
        }
        if (playingHeld) {
            playingHeld = false
            LogBus.log("[volume] other app quiet: publishing session state ($tag)")
        }
        lastPublishAtMs = SystemClock.uptimeMillis()
        publishedOverForeign = foreignAudioPlaying
        publishActive(s)
        return true
    }

    @Volatile
    private var playingHeld = false

    /** Set once a publish has been seen to stop another app (this cast). */
    @Volatile
    private var publishBackedOff = false

    @Volatile
    private var lastPublishAtMs: Long = -1

    /** Was another app playing when we last published? */
    @Volatile
    private var publishedOverForeign = false

    /** Time (uptime ms) of the last session re-rank, or null. */
    @Volatile
    private var lastReRankMs: Long? = null

    /**
     * Re-rank the session (1.3.15, round-3 research §1–2): publish
     * PAUSED then immediately PLAYING again, back-to-back on the main
     * thread, same session and token. The PLAYING re-entry from PAUSED
     * is a state transition, so AOSP moves the session to the top of
     * the stack — the one thing re-publishing PLAYING cannot do. No
     * session recreation (unlike retake, so the notification's
     * MediaStyle token stays valid and no rebuild is needed), no
     * delay between the two publishes, and publishing a state never
     * invokes the session callback, so the cast cannot stop.
     */
    private fun reRank(reason: String) {
        val s = session ?: return
        // Backed-off (an earlier publish paused the other app): skip while
        // it plays; see publishActiveUnlessBackedOff.
        if (publishBackedOff && foreignAudioPlaying) return
        lastPublishAtMs = SystemClock.uptimeMillis()
        publishedOverForeign = foreignAudioPlaying
        try {
            provider?.setCurrentVolume(CastEngine.volumePct)
            publishPaused(s)
            publishActive(s)
            lastReRankMs = SystemClock.uptimeMillis()
            LogBus.log(
                "[volume] re-ranked session (PAUSED→CONNECTING) " +
                    "reason=$reason",
            )
        } catch (_: Exception) {
        }
    }

    /** Evaluate the re-rank decision on a heartbeat boundary. */
    private fun maybeReRank() {
        val app = appContext ?: return
        val enabled = try {
            Prefs.volumeReRank(app)
        } catch (_: Exception) {
            true
        }
        val leakMs = PhoneSilencer.lastLeakAtMs.takeIf { it >= 0 }
        val reason = SessionReclaim.ReRanker.shouldReRank(
            casting = casting,
            enabled = enabled,
            nowMs = SystemClock.uptimeMillis(),
            lastReRankMs = lastReRankMs,
            foreignSessionPlaying = foreignPlayingSeen,
            foreignAudioPlaying = foreignAudioPlaying,
            lastLeakMs = leakMs,
        ) ?: return
        reRank(reason)
    }

    /** Re-claim tracker (1.3.2): fires only on the falling edge of
     *  foreign playback while casting (see SessionReclaim). */
    private val reclaimTracker = SessionReclaim.Tracker()

    /** Set while a foreign session is currently PLAYING (rising-edge
     *  log only — one "competing session active" line per episode). */
    @Volatile
    private var foreignPlayingSeen = false

    /**
     * Called by the media-session watcher on every active-session
     * change: whether any non-Airvia session is currently PLAYING.
     * Re-asserts the volume session exactly when a foreign session
     * goes quiet mid-cast. Inert while nothing is casting (the
     * tracker resets) and harmless without notification access (the
     * watcher never calls this then).
     *
     * @param detail "package:STATE" per foreign session (1.3.14,
     *  research §9.4), or null when there is none to name.
     */
    fun onForeignSessionsChanged(foreignPlaying: Boolean, detail: String? = null) {
        if (!casting) {
            reclaimTracker.update(false, foreignPlaying)
            foreignPlayingSeen = false
            return
        }
        // 1.3.14 diagnostics: log the competing session (package +
        // state) when it goes active — once per episode — and again
        // with the re-claim when it goes quiet.
        if (foreignPlaying && !foreignPlayingSeen) {
            foreignPlayingSeen = true
            if (detail != null) {
                LogBus.log("[volume] competing session active: $detail")
            }
        } else if (!foreignPlaying) {
            foreignPlayingSeen = false
        }
        if (reclaimTracker.update(true, foreignPlaying)) {
            val suffix = if (detail != null) " ($detail)" else ""
            LogBus.log("[volume] re-claimed keys (other app's session went quiet)$suffix")
            refresh()
        }
    }

    @Volatile
    var casting: Boolean = false
        private set

    /** True while setPlaybackToRemote is currently in effect (1.3.14
     *  diagnostic state for [logSessionState]). */
    @Volatile
    private var remotePlayback = false

    /**
     * Heartbeat re-assertion (1.3.1, issue #5): re-publish the PLAYING
     * state every few seconds so the session stays alive and eligible.
     *
     * Corrected in 1.3.15 (round-2 research §3): re-publishing an
     * identical PLAYING state does NOT re-rank the session — AOSP only
     * moves a session to the top of the stack on a state TRANSITION
     * into PLAYING. The heartbeat is liveness only; the ranking
     * mechanism is the PAUSED→PLAYING re-rank ([reRank]), evaluated
     * every 5th heartbeat (20 s) while a foreign-playback signal is
     * present ([maybeReRank]).
     */
    private const val HEARTBEAT_MS = 4_000L

    /** Heartbeats since the cast started (re-rank every 5th = 20 s). */
    private var heartbeatCount = 0

    private val heartbeat = object : Runnable {
        override fun run() {
            if (!casting) return
            assertRemote()
            // 1.3.14 diagnostics (research §9.2): session state on
            // every heartbeat, so a tester report can prove whether
            // the system is picking this session.
            logSessionState("heartbeat")
            heartbeatCount++
            if (heartbeatCount % 5 == 0) maybeReRank()
            main.postDelayed(this, HEARTBEAT_MS)
        }
    }

    /** Activate/deactivate remote-volume routing with the cast state. */
    fun setCasting(active: Boolean) {
        val was = casting
        casting = active
        if (active && !was) {
            castEpoch++
            publishBackedOff = false
            // 1.3.20 nit (PR #18 review): a foreign start edge from
            // before this cast must not make the first user pause
            // look like system arbitration.
            foreignStartedAtMs = null
            playingHeld = false
            heartbeatCount = 0
            lastReRankMs = null
            main.removeCallbacks(heartbeat)
            main.postDelayed(heartbeat, HEARTBEAT_MS)
        } else if (!active) {
            main.removeCallbacks(heartbeat)
        }
        main.post {
            val s = session ?: return@post
            val vp = provider ?: return@post
            try {
                if (active) {
                    vp.setCurrentVolume(CastEngine.volumePct)
                    s.setPlaybackToRemote(vp)
                    remotePlayback = true
                    s.isActive = true
                    publishActiveUnlessBackedOff(s, "cast-start")
                    // 1.3.14 diagnostics (research §9.2).
                    logSessionState("cast-start")
                } else {
                    publishStopped(s)
                    s.isActive = false
                    s.setPlaybackToLocal(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    remotePlayback = false
                }
            } catch (_: Exception) {
            }
        }
    }

    /** Session-state diagnostic (1.3.14, research §9.2): isActive,
     *  playback state, playback type (remote vs local), and whether
     *  setPlaybackToRemote is currently in effect. */
    private fun logSessionState(tag: String) {
        try {
            val s = session
            if (s == null) {
                LogBus.log("[volume] session state ($tag): no session")
                return
            }
            val state = s.controller?.playbackState?.state
            val stateName = when (state) {
                PlaybackState.STATE_PLAYING -> "PLAYING"
                PlaybackState.STATE_PAUSED -> "PAUSED"
                PlaybackState.STATE_STOPPED -> "STOPPED"
                PlaybackState.STATE_BUFFERING -> "BUFFERING"
                PlaybackState.STATE_NONE -> "NONE"
                PlaybackState.STATE_ERROR -> "ERROR"
                PlaybackState.STATE_FAST_FORWARDING -> "FAST_FORWARDING"
                PlaybackState.STATE_REWINDING -> "REWINDING"
                PlaybackState.STATE_SKIPPING_TO_PREVIOUS -> "SKIPPING_TO_PREVIOUS"
                PlaybackState.STATE_SKIPPING_TO_NEXT -> "SKIPPING_TO_NEXT"
                PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> "SKIPPING_TO_QUEUE_ITEM"
                PlaybackState.STATE_CONNECTING -> "CONNECTING"
                else -> "state=$state"
            }
            val playback = if (remotePlayback) "remote" else "local"
            LogBus.log(
                "[volume] session state ($tag): isActive=${s.isActive} " +
                    "state=$stateName playback=$playback " +
                    "setPlaybackToRemote=$remotePlayback",
            )
        } catch (_: Exception) {
        }
    }

    /** One re-assertion pass (shared by [refresh] and the heartbeat). */
    private fun assertRemote() {
        val s = session ?: return
        val vp = provider ?: return
        try {
            vp.setCurrentVolume(CastEngine.volumePct)
            s.setPlaybackToRemote(vp)
            remotePlayback = true
            s.isActive = true
            publishActiveUnlessBackedOff(s, "assert")
        } catch (_: Exception) {
        }
    }

    /**
     * Re-assert the remote-volume session (1.3.0, issue #5): some OEM
     * session stacks — Xiaomi HyperOS/MIUI in particular — rank
     * sessions by playback state, and a session that never published a
     * PlaybackState loses volume-key routing to the phone stream (whose
     * changes PhoneSilencer then swallows, so the buttons appear
     * dead). Publishing STATE_PLAYING + metadata keeps the session
     * alive and eligible. Note (1.3.15): re-asserting is liveness
     * only — it does not re-rank (see the heartbeat comment); the
     * ranking mechanism is the PAUSED→PLAYING re-rank.
     */
    fun refresh() {
        if (!casting) return
        main.post { assertRemote() }
    }

    private fun publishPaused(s: MediaSession) {
        s.setPlaybackState(
            PlaybackState.Builder()
                .setState(PlaybackState.STATE_PAUSED, 0L, 0.0f)
                .setActions(
                    PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_PLAY_PAUSE,
                )
                .build(),
        )
    }

    /**
     * The session's active state. AOSP moves a session to the top of the
     * stack on a transition into PLAYING, BUFFERING or CONNECTING
     * (MediaSessionRecord TRANSITION_PRIORITY_STATES) and counts all three
     * as "active playback" for the default volume session, so CONNECTING
     * ranks exactly like PLAYING. Speed 0: nothing plays locally.
     */
    private fun publishActive(s: MediaSession) {
        s.setPlaybackState(
            PlaybackState.Builder()
                .setState(ACTIVE_STATE, 0L, 0.0f)
                .setActions(
                    PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_PLAY_PAUSE,
                )
                .build(),
        )
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Airvia")
                .putString(
                    MediaMetadata.METADATA_KEY_ARTIST,
                    "Casting device audio",
                )
                .build(),
        )
    }

    private const val ACTIVE_STATE = PlaybackState.STATE_CONNECTING

    private fun publishStopped(s: MediaSession) {
        try {
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_STOPPED, 0L, 0.0f)
                    .build(),
            )
        } catch (_: Exception) {
        }
    }

    /** Keep the provider's notion of the current volume in sync. */
    fun updateVolume(percent: Int) {
        try {
            provider?.setCurrentVolume(percent.coerceIn(0, 100))
        } catch (_: Exception) {
        }
    }
}
