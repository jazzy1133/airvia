package com.opus.airvia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings

/**
 * Foreground service that owns the cast pipeline: the MediaProjection
 * (user consent, one per service run), the device-audio capture, the
 * broadcast hub, the HTTP stream server, and the now-playing watcher.
 *
 * [CastEngine] sessions are added on top of the running pipeline —
 * casting to a second speaker does not restart capture or need fresh
 * consent. The service lives while at least one session is active and
 * shuts down when the last one ends.
 */
class CastService : Service() {
    companion object {
        private const val ACTION_START = "com.opus.airvia.START"
        private const val ACTION_STOP = "com.opus.airvia.STOP"
        private const val ACTION_NOTIF_TAKE_VOL = "com.opus.airvia.NOTIF_TAKE_VOL"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_DATA = "data"
        private const val NOTIF_ID = 42
        private const val CHANNEL_ID = "airvia_cast"

        fun startIntent(
            ctx: Context,
            resultCode: Int,
            data: Intent?,
            speaker: Speaker,
        ): Intent = Intent(ctx, CastService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_RESULT_CODE, resultCode)
            if (data != null) putExtra(EXTRA_DATA, data)
            // The speaker crosses into the service flattened to extras;
            // SpeakerWire owns the field set (see its doc: a field it
            // omits silently defaults on the far side).
            for ((key, value) in SpeakerWire.encode(speaker)) {
                when (value) {
                    is Int -> putExtra(key, value)
                    is String -> putExtra(key, value)
                }
            }
        }

        fun stopIntent(ctx: Context): Intent =
            Intent(ctx, CastService::class.java).apply { action = ACTION_STOP }

        fun speakerFromIntent(intent: Intent): Speaker? {
            val extras = intent.extras ?: return null
            val m = HashMap<String, Any?>()
            for (key in extras.keySet()) {
                @Suppress("DEPRECATION")
                m[key] = extras.get(key)
            }
            return SpeakerWire.decode(m)
        }
    }

    /** The app logo's exact PNG bytes (res/raw is stored verbatim in
     *  the APK — the file is a byte-identical copy of the launcher
     *  icon), used as placeholder artwork. Loaded once, lazily. */
    private val logoBytes: ByteArray? by lazy {
        try {
            // Looked up by name: this build pipeline generates the app R
            // class only after the Kotlin step, so sources never
            // reference R directly (no other file does).
            val id = resources.getIdentifier("airvia_logo", "raw", packageName)
            check(id != 0) { "raw/airvia_logo missing" }
            resources.openRawResource(id).use { it.readBytes() }
        } catch (e: Exception) {
            LogBus.log("[service] placeholder logo unavailable: ${e.message}")
            null
        }
    }

    private fun logoPngBytes(): ByteArray? = logoBytes

    private var projection: MediaProjection? = null
    private var capture: CaptureSource? = null
    private var broadcast: BroadcastCapture? = null
    private var streamServer: StreamServer? = null
    private var watcher: NowPlayingWatcher? = null
    private var shuttingDown = false

    private val engineListener: (CastEngine.State) -> Unit = {
        updateNotification()
        // Keep the remote-volume session the OEM stack's volume
        // target (issue #5) and the QS tile fresh on every change.
        VolumeKeys.refresh()
        try {
            android.service.quicksettings.TileService.requestListeningState(
                this,
                android.content.ComponentName(this, CastTileService::class.java),
            )
        } catch (_: Exception) {
        }
        if (CastEngine.activeCount == 0 && projection != null) {
            LogBus.log("[service] last session ended — shutting down")
            shutdown()
        }
    }

    override fun onCreate() {
        super.onCreate()
        CrashLogAndroid.init(this)
        // Heal a phone volume a previous (killed) run left zeroed.
        PhoneSilencer.healIfStale(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Casting", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> {
                CastEngine.stopAll()
                shutdown()
            }
            ACTION_NOTIF_TAKE_VOL -> {
                // Manual volume re-claim (1.3.2): fresh session, same
                // stream — the stop-restart dance minus the restart.
                VolumeKeys.retake()
                updateNotification()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val speaker = speakerFromIntent(intent) ?: run {
            LogBus.log("[service] start intent missing speaker")
            if (projection == null) shutdown()
            return
        }
        shuttingDown = false
        if (projection == null) {
            // First speaker of this run: bring the whole pipeline up.
            // 1.3.14: the service is a playback service as well as a
            // projection service (research Option 1) — the runtime
            // type matches the manifest declaration.
            startForeground(
                NOTIF_ID,
                buildNotification("Connecting…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
            try {
                setupPipeline(intent)
            } catch (e: Exception) {
                LogBus.log("[service] start failed: ${e.message}")
                shutdown()
                return
            }
        }
        // Per-speaker memory: last speaker (AirPlay reconnect card).
        if (speaker.kind == SpeakerKind.AIRPLAY) {
            Prefs.saveLastSpeaker(this, speaker)
        }
        CastEngine.startSpeaker(speaker)
        updateNotification()
    }

    /** Projection + capture + broadcast + stream server + watcher. */
    private fun setupPipeline(intent: Intent) {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
            ?: throw IllegalStateException("missing capture consent data")
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = mpm.getMediaProjection(resultCode, data)
            ?: throw IllegalStateException("MediaProjection unavailable")
        // Android 14 requires a registered callback before capture.
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                LogBus.log("[service] projection stopped by system")
                shutdown()
            }
        }, Handler(Looper.getMainLooper()))
        projection = proj

        Prefs.loadEq(this)
        val pipelineRate = if (Prefs.hiRes48k(this)) 48000 else 44100
        Eq.useRate(pipelineRate)
        if (pipelineRate != 44100) {
            LogBus.log("[service] hi-res mode: pipeline at 48 kHz")
        }

        // Per-app capture selection (empty set = all apps).
        val selectedPackages = Prefs.capturePackages(this)
        val uids = selectedPackages.mapNotNull { pkg ->
            try {
                packageManager.getApplicationInfo(pkg, 0).uid
            } catch (_: Exception) {
                null
            }
        }
        val cap = CaptureSource(proj, uids, pipelineRate)
        val hub = BroadcastCapture(pipelineRate)
        cap.onSamples = { samples -> hub.push(samples) }
        cap.start()
        capture = cap
        broadcast = hub

        val server = StreamServer(hub)
        server.start()
        streamServer = server

        VolumeKeys.init(this)
        VolumeKeys.stopHandler = {
            CastEngine.stopAll()
            shutdown()
        }
        VolumeKeys.setCasting(true)

        // Silence the phone itself while casting (capture is pre-fader,
        // so the speaker keeps full level). Released in teardownCast.
        PhoneSilencer.engage(this)

        CastEngine.volumeSaver = { sp, pct -> Prefs.saveVolume(this, sp, pct) }
        CastEngine.volumeLoader = { sp -> Prefs.volumeFor(this, sp) }
        // 1.3.17: per-speaker lip-sync trim (issue #8).
        CastEngine.delayLoader = { sp -> Prefs.lipSyncMs(this, sp) }
        // 1.3.2: per-speaker mute persistence.
        CastEngine.muteSaver = { sp, state -> Prefs.saveMuteState(this, sp, state) }
        CastEngine.muteLoader = { sp -> Prefs.muteStateFor(this, sp) }
        CastEngine.streamUrlProvider = { server.streamUrl() }
        // HAP persistent pairing (PIN pairing): identity + credentials
        // from Prefs, PIN entry bridged to the activity's dialog, and
        // the placeholder track info for metadata-less sessions.
        CastEngine.identityProvider = { Prefs.controllerIdentity(this) }
        CastEngine.credentialsLoader = { sp -> Prefs.credentialsFor(this, sp) }
        CastEngine.credentialsSaver = { sp, creds -> Prefs.saveCredentials(this, sp, creds) }
        CastEngine.pinProvider = { sp -> PinRequestBus.requestPin(sp.name) }
        CastEngine.raopPinProvider = { sp ->
            PinRequestBus.requestPin(sp.name, PinRequestBus.PinPurpose.RAOP)
        }
        // 1.3.0: profiles, routing memory, auto-reconnect.
        CastEngine.profileLoader = { sp -> Prefs.profileFor(this, sp) }
        CastEngine.protocolPrefLoader = { sp -> Prefs.protocolPref(this, sp) }
        CastEngine.learnedLoader = { sp -> Prefs.learnedProtocol(this, sp) }
        CastEngine.learnedSaver = { sp, proto ->
            Prefs.saveLearnedProtocol(this, sp, proto)
        }
        CastEngine.reconnectEnabled = { Prefs.autoReconnect(this) }
        // 1.3.13: learned NTP-rejection → PTP forcing, PTP watchdog
        // switch, and the stable sender identity for the deterministic
        // PTP clock ID (OwnTone clock_id_seed rule).
        CastEngine.ptpForcedHostsLoader = { Prefs.ptpForcedHosts(this) }
        CastEngine.ptpForcedHostSaver = { host -> Prefs.savePtpForcedHost(this, host) }
        CastEngine.ptpForcedHostRemover = { host -> Prefs.removePtpForcedHost(this, host) }
        CastEngine.ptpWatchdogEnabled = { Prefs.ptpWatchdog(this) }
        CastEngine.legacyAvrV2Enabled = { Prefs.legacyAvrV2(this) }
        try {
            com.opus.airvia.ap2.PtpMaster.setSenderIdentity(
                Prefs.controllerIdentity(this).identifier,
            )
        } catch (_: Exception) {
        }
        registerNetworkCallback()
        registerKeyPermissionObserver()
        CastEngine.placeholderProvider = {
            if (Prefs.placeholderMetadata(this)) {
                CastEngine.PlaceholderTrack(
                    Dmap.PLACEHOLDER_TITLE, Dmap.PLACEHOLDER_ARTIST, logoPngBytes(),
                )
            } else {
                null
            }
        }
        CastEngine.placeholderRefusedLoader = { sp ->
            Prefs.placeholderRefused(this, sp)
        }
        CastEngine.placeholderRefusedSaver = { sp ->
            Prefs.savePlaceholderRefused(this, sp)
        }
        registerChromecastStarter()
        registerStandingDiscovery()
        CastEngine.addListener(engineListener)
        CastEngine.attachSource(hub)

        watcher = NowPlayingWatcher(this).also { it.start() }
    }

    /**
     * Chromecast hook: present only when the Cast SDK made it into the
     * build (see cast/CastIntegration). Reflection keeps the service
     * compiling and running identically when it is absent.
     */
    private fun registerChromecastStarter() {
        try {
            val cls = Class.forName("com.opus.airvia.cast.CastIntegration")
            val method = cls.getMethod(
                "starter", Context::class.java,
            )
            @Suppress("UNCHECKED_CAST")
            CastEngine.chromecastStarter =
                method.invoke(null, this) as? (Speaker, String) -> CastEngine.LiveSession?
            if (CastEngine.chromecastStarter != null) {
                LogBus.log("[service] Chromecast support registered")
            }
        } catch (_: ClassNotFoundException) {
            // Cast SDK not in this build — Chromecast speakers stay hidden.
        } catch (e: Exception) {
            LogBus.log("[service] Chromecast unavailable: ${e.message}")
        }
    }

    /**
     * Chromecast standing discovery (1.3.9, Fix 6): keep one Cast
     * discovery callback registered for the service lifetime so
     * MediaRouter does not prune the routes while MainActivity is
     * paused. Same reflection pattern as [registerChromecastStarter];
     * best-effort — discovery already works via polls without it.
     */
    private fun registerStandingDiscovery() {
        try {
            val cls = Class.forName("com.opus.airvia.cast.CastIntegration")
            val method = cls.getMethod("startStandingDiscovery", Context::class.java)
            method.invoke(null, this)
        } catch (_: ClassNotFoundException) {
            // Cast SDK not in this build.
        } catch (e: Exception) {
            LogBus.log("[service] standing Cast discovery unavailable: ${e.message}")
        }
    }

    private fun unregisterStandingDiscovery() {
        try {
            val cls = Class.forName("com.opus.airvia.cast.CastIntegration")
            val method = cls.getMethod("stopStandingDiscovery")
            method.invoke(null)
        } catch (_: ClassNotFoundException) {
            // Cast SDK not in this build.
        } catch (_: Exception) {
        }
    }

    /** No "Airvia" title: the system header already names the app. */
    private fun buildNotification(title: String, text: String? = null): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Manual volume re-claim (1.3.2): fresh session, stream untouched.
        val takeVol = PendingIntent.getService(
            this, 3,
            Intent(this, CastService::class.java).apply {
                action = ACTION_NOTIF_TAKE_VOL
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(notificationIcon())
            .setContentTitle(title)
            .setContentText(text)
            // Expanding shows every speaker when the line is too long.
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_pause, "Stop", stop,
                ).build(),
            )
            .setOngoing(true)
        // With Volume control running the buttons already work, so
        // the manual re-claim is only offered without it.
        if (NotificationText.offerTakeVolume(
                VolumeKeyService.isEnabled(this), VolumeKeyService.connected,
            )
        ) {
            builder.addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_lock_silent_mode_off, "Take volume", takeVol,
                ).build(),
            )
        }
        // Deliberately not linked to the volume MediaSession: a
        // MediaStyle notification is drawn by the system as a media
        // player card, which drops these actions (and HyperOS hid it
        // behind the playing app's card). The session stays active on
        // its own for the hardware volume keys.
        return builder.build()
    }

    /** Looked up by name: the manual build generates R after Kotlin. */
    private fun notificationIcon(): Int =
        resources.getIdentifier("ic_notification", "drawable", packageName)
            .takeIf { it != 0 } ?: applicationInfo.icon

    // --- Volume control permission -------------------------------------

    private var keyPermissionObserver: ContentObserver? = null

    /** Redraw the notification when Volume control is switched or (un)bound. */
    private fun registerKeyPermissionObserver() {
        if (keyPermissionObserver != null) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = updateNotification()
        }
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            observer,
        )
        keyPermissionObserver = observer
        VolumeKeyService.connectionListener = { updateNotification() }
    }

    private fun unregisterKeyPermissionObserver() {
        VolumeKeyService.connectionListener = null
        keyPermissionObserver?.let { contentResolver.unregisterContentObserver(it) }
        keyPermissionObserver = null
    }

    // --- network-change assist for auto-reconnect -----------------------

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                LogBus.log("[service] network available — nudging reconnects")
                CastEngine.kickReconnects()
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        } catch (e: Exception) {
            LogBus.log("[service] network callback unavailable: ${e.message}")
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            getSystemService(ConnectivityManager::class.java)
                ?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    private fun updateNotification() {
        if (projection == null) return
        val names = NotificationText.speakers(
            CastEngine.snapshot().map {
                it.speaker.name to (it.state == CastEngine.State.STREAMING)
            },
        )
        try {
            getSystemService(NotificationManager::class.java)
                .notify(
                    NOTIF_ID,
                    if (names.isEmpty()) {
                        buildNotification("Casting")
                    } else {
                        buildNotification("Casting to", names)
                    },
                )
        } catch (_: Exception) {
        }
    }

    private fun teardownCast() {
        try {
            unregisterStandingDiscovery()
        } catch (_: Exception) {
        }
        try {
            CastEngine.removeListener(engineListener)
        } catch (_: Exception) {
        }
        CastEngine.stopAll()
        CastEngine.detachSource()
        CastEngine.chromecastStarter = null
        CastEngine.streamUrlProvider = null
        CastEngine.identityProvider = null
        CastEngine.credentialsLoader = null
        CastEngine.credentialsSaver = null
        CastEngine.pinProvider = null
        CastEngine.raopPinProvider = null
        CastEngine.placeholderProvider = null
        CastEngine.placeholderRefusedLoader = null
        CastEngine.placeholderRefusedSaver = null
        CastEngine.muteSaver = null
        CastEngine.muteLoader = null
        // delayLoader stays wired like volumeLoader: a later
        // automation/reconnect cast must keep the speaker's trim.
        CastEngine.profileLoader = null
        CastEngine.protocolPrefLoader = null
        CastEngine.learnedLoader = null
        CastEngine.learnedSaver = null
        CastEngine.reconnectEnabled = null
        CastEngine.ptpForcedHostsLoader = null
        CastEngine.ptpForcedHostSaver = null
        CastEngine.ptpForcedHostRemover = null
        CastEngine.ptpWatchdogEnabled = null
        CastEngine.legacyAvrV2Enabled = null
        unregisterNetworkCallback()
        unregisterKeyPermissionObserver()
        try {
            watcher?.stop()
        } catch (_: Exception) {
        }
        watcher = null
        try {
            streamServer?.stop()
        } catch (_: Exception) {
        }
        streamServer = null
        try {
            capture?.stop()
        } catch (_: Exception) {
        }
        capture = null
        try {
            broadcast?.finish()
        } catch (_: Exception) {
        }
        broadcast = null
        try {
            projection?.stop()
        } catch (_: Exception) {
        }
        projection = null
        PhoneSilencer.release(this)
        VolumeKeys.stopHandler = null
        VolumeKeys.setCasting(false)
    }

    @Synchronized
    private fun shutdown() {
        if (shuttingDown) return
        shuttingDown = true
        teardownCast()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
