package com.opus.airvia

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.opus.airvia.dlna.Dlna
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.delay

/**
 * Airvia — stream ALL your Android audio to AirPlay 2, DLNA/Sonos and
 * Chromecast speakers, several at once, each with its own volume.
 *
 * Compose/Material 3 UI over the multi-speaker cast engine: pick
 * speakers (or enter an IP), grant the one-time capture consent Android
 * requires, and every app's sound plays on them.
 */
class MainActivity : ComponentActivity() {
    companion object {
        private const val REQ_NOTIF = 43

        /** How long the scan spinner shows after open/rescan. */
        private const val SCAN_WINDOW_MS = 8_000L

        /** Intent extra (String): speaker name/IP to auto-cast to —
         *  set by the Tasker/MacroDroid receiver (1.3.0). */
        const val EXTRA_AUTO_CAST = "com.opus.airvia.AUTO_CAST"

        /** Splash plays once per process, not per activity recreate. */
        private var splashShownThisProcess = false
    }

    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    private var hiRes by mutableStateOf(false)
    private var autoReconnect by mutableStateOf(true)
    // Chromecast fix toggles (1.3.9, issue #9) — Tune-tab switches.
    private var castFixEndZombie by mutableStateOf(true)
    private var castFixWaitForClient by mutableStateOf(true)
    private var castFixAsyncInit by mutableStateOf(true)
    private var castFixDedupeByDeviceId by mutableStateOf(true)
    private var castFixStandingDiscovery by mutableStateOf(true)
    private var castFixMainHopTimeout by mutableStateOf(true)
    // Mid-session PTP watchdog (1.3.13) — Tune-tab switch.
    private var ptpWatchdog by mutableStateOf(true)
    // Volume-session re-rank (1.3.15, issue #11) — Tune-tab switch.
    private var volumeReRank by mutableStateOf(true)
    // Legacy AVR session v2 (1.3.20, issue #14) — Tune-tab switch.
    private var legacyAvrV2 by mutableStateOf(true)
    // Follow speaker address changes (1.3.18, issue #11) — Tune-tab
    // switch over the live re-resolve swap + moved-device eviction.
    private var followAddressChanges by mutableStateOf(true)
    private var protocolPrefs by mutableStateOf<Map<String, ProtocolPref>>(emptyMap())
    private var pairings by mutableStateOf<Map<String, Boolean>>(emptyMap())
    private var optionsSpeaker by mutableStateOf<Speaker?>(null)
    private var optGains by mutableStateOf(DoubleArray(DspProcessor.BAND_COUNT))
    private var optPreamp by mutableStateOf(0.0)
    private var optDelayMs by mutableStateOf(0)
    private var optMaxVol by mutableStateOf(100)
    private var optGentle by mutableStateOf(true)
    private var doctorSpeaker by mutableStateOf<Speaker?>(null)
    private var doctorSteps by mutableStateOf<List<DoctorStep>>(emptyList())
    private var doctorRunning by mutableStateOf(false)
    private var updateOffer by mutableStateOf<UpdateCheck.ReleaseInfo?>(null)
    private var updateStatus by mutableStateOf("")
    private var showSplash by mutableStateOf(false)
    private var pendingAutoCast by mutableStateOf<String?>(null)
    private var autoCastDeadlineMs: Long = 0

    // Compose-observable UI state (written from engine/discovery callbacks).
    private var tab by mutableStateOf(0)
    /** Settings sub-page: the connection log (developer mode only). */
    private var showLogs by mutableStateOf(false)
    private var showApps by mutableStateOf(false)
    private var airplaySpeakers by mutableStateOf<List<Speaker>>(emptyList())
    private var dlnaSpeakers by mutableStateOf<List<Speaker>>(emptyList())
    private var castSpeakers by mutableStateOf<List<Speaker>>(emptyList())
    private var scanning by mutableStateOf(false)
    private var castState by mutableStateOf(CastEngine.State.IDLE)
    private var activeSpeakers by mutableStateOf<List<Speaker>>(emptyList())
    private var sessionStates by mutableStateOf<Map<String, CastEngine.State>>(emptyMap())
    private var sessionVolumes by mutableStateOf<Map<String, Int>>(emptyMap())
    private var sessionProtocols by mutableStateOf<Map<String, String>>(emptyMap())
    private var sessionMuted by mutableStateOf<Map<String, Boolean>>(emptyMap())
    private var castError by mutableStateOf<String?>(null)
    private var logLines by mutableStateOf<List<String>>(emptyList())
    private var hostInput by mutableStateOf("")
    private var portInput by mutableStateOf("7000")
    private var sleepMinutes by mutableStateOf(CastEngine.sleepMinutes)
    private var sleepRemainingMin by mutableStateOf(0)
    private var lastSpeaker by mutableStateOf<Speaker?>(null)
    private var eqGains by mutableStateOf(DoubleArray(DspProcessor.BAND_COUNT))
    private var eqPreamp by mutableStateOf(0.0)
    private var nowPlaying by mutableStateOf<NowPlayingInfo?>(null)
    private var metaAccessGranted by mutableStateOf(false)
    private var notificationsEnabled by mutableStateOf(true)
    private var permissionPromptDone by mutableStateOf(true)
    /** Android's own notification popup is up; our dialog waits for it. */
    private var awaitingNotifPopup by mutableStateOf(false)
    private var keyServiceEnabled by mutableStateOf(false)
    private var keyServiceStuck by mutableStateOf(false)
    private var batteryExempt by mutableStateOf(true)
    private var keyLeakAt by mutableStateOf(0L)
    private var keyRoutedAt by mutableStateOf(0L)
    private var installedApps by mutableStateOf<List<AppEntry>>(emptyList())
    private var selectedApps by mutableStateOf<Set<String>>(emptySet())
    private var placeholderMeta by mutableStateOf(true)
    // Per-speaker lip-sync trim (1.3.17, issue #8), keyed by
    // Speaker.key; refreshed from Prefs when the Tune tab shows.
    private var lipSyncValues by mutableStateOf<Map<String, Int>>(emptyMap())

    // HAP PIN prompt (driven by PinRequestBus from the engine thread).
    private var pinPromptSpeaker by mutableStateOf<String?>(null)
    private var devMode by mutableStateOf(false)
    private var audible by mutableStateOf(true)
    /** Per-speaker status; reassigned by the 400 ms sync, and Compose's
     *  structural equality skips recomposition when nothing changed. */
    private var speakerStatuses by mutableStateOf<Map<String, SpeakerStatus>>(emptyMap())
    private var pinPromptPurpose by mutableStateOf<PinRequestBus.PinPurpose?>(null)
    private var pinText by mutableStateOf("")

    private var discovery: SpeakerDiscovery? = null
    private var pendingSpeaker: Speaker? = null

    /**
     * Zero-results re-check (1.3.1): ~6 s after a resume, if discovery
     * still shows no AirPlay speakers, re-kick the browse once — with
     * the discovery-level start retries this makes a cold first launch
     * behave like a warm one (issue #5).
     */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    /** The spinner shows for a short window after a (re)scan, not forever:
     *  discovery keeps listening in the background regardless. */
    private val scanWindowEnd = Runnable { scanning = false }

    private fun beginScanWindow() {
        scanning = true
        mainHandler.removeCallbacks(scanWindowEnd)
        mainHandler.postDelayed(scanWindowEnd, SCAN_WINDOW_MS)
    }

    private val zeroResultsRecheck = Runnable {
        if (airplaySpeakers.isEmpty()) {
            LogBus.log("[ui] no speakers found yet — re-browsing")
            discovery?.restartBrowse()
        }
    }
    private val dlnaScanRunning = AtomicBoolean(false)
    private val castScanRunning = AtomicBoolean(false)

    private val recordPermLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            requestCaptureConsent()
        } else {
            LogBus.log("[ui] microphone permission denied — needed by Android for audio capture")
            pendingSpeaker?.let {
                CastEngine.setStatus(it, SpeakerStatus(StatusKind.CONSENT_DENIED, "microphone permission denied"))
            }
            pendingSpeaker = null
        }
    }

    private val captureLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val sp = pendingSpeaker
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null && sp != null) {
            startForegroundService(CastService.startIntent(this, result.resultCode, data, sp))
        } else {
            LogBus.log("[ui] capture consent denied — cannot cast without it")
            sp?.let {
                CastEngine.setStatus(it, SpeakerStatus(StatusKind.CONSENT_DENIED, "capture consent denied"))
            }
        }
        pendingSpeaker = null
    }

    private val engineListener: (CastEngine.State) -> Unit = { syncFromEngine() }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Draw behind the status and navigation bars (M3 edge-to-edge);
        // Scaffold/TopAppBar/NavigationBar consume the insets themselves.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        CrashLogAndroid.init(this)
        PhoneSilencer.healIfStale(this)
        Prefs.loadEq(this)
        eqGains = Prefs.eqGains(this)
        eqPreamp = Prefs.eqPreamp(this)
        selectedApps = Prefs.capturePackages(this)
        placeholderMeta = Prefs.placeholderMetadata(this)
        themeMode = themeModeOf(this)
        hiRes = Prefs.hiRes48k(this)
        autoReconnect = Prefs.autoReconnect(this)
        devMode = Prefs.devMode(this)
        castFixEndZombie = Prefs.castFixEndZombie(this)
        castFixWaitForClient = Prefs.castFixWaitForClient(this)
        castFixAsyncInit = Prefs.castFixAsyncInit(this)
        castFixDedupeByDeviceId = Prefs.castFixDedupeByDeviceId(this)
        castFixStandingDiscovery = Prefs.castFixStandingDiscovery(this)
        castFixMainHopTimeout = Prefs.castFixMainHopTimeout(this)
        ptpWatchdog = Prefs.ptpWatchdog(this)
        volumeReRank = Prefs.volumeReRank(this)
        legacyAvrV2 = Prefs.legacyAvrV2(this)
        followAddressChanges = Prefs.followAddressChanges(this)
        // 1.3.13: fix the PTP clock identity from the stable sender
        // identity now, so the doctor path (which runs without the
        // cast service) gets the deterministic clock ID too.
        try {
            com.opus.airvia.ap2.PtpMaster.setSenderIdentity(
                Prefs.controllerIdentity(this).identifier,
            )
        } catch (_: Exception) {
        }
        handleAutoCastIntent(intent)
        showSplash = !splashShownThisProcess
        permissionPromptDone = Prefs.permissionPromptDone(this)
        CastEngine.addListener(engineListener)
        discovery = SpeakerDiscovery(
            this,
            onChanged = { found ->
                airplaySpeakers = found
                healLastSpeaker(found)
            },
            followAddressChanges = { Prefs.followAddressChanges(this) },
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            awaitingNotifPopup = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        loadInstalledApps()
        LogBus.log("Airvia ready — pick a speaker to cast all device audio")
        syncFromEngine()
        setContent {
            AirviaTheme(themeMode) {
                LaunchedEffect(Unit) {
                    maybeCheckUpdates(force = false)
                    while (true) {
                        syncFromEngine()
                        nowPlaying = NowPlaying.current
                        pinPromptSpeaker = PinRequestBus.pendingSpeaker
                        speakerStatuses = computeStatuses()
                        pinPromptPurpose = PinRequestBus.pendingPurpose
                        if (pinPromptSpeaker == null && pinText.isNotEmpty()) {
                            pinText = ""
                        }
                        if (tab == 2 && showLogs) logLines = LogBus.snapshot()
                        if (tab == 1) refreshLipSyncValues()
                        resolvePendingAutoCast()
                        refreshProtocolPrefs()
                        delay(400)
                    }
                }
                Box(Modifier.fillMaxSize()) {
                    if (themeMode == ThemeMode.GLASS) GlassBackdrop()
                    AirviaApp()
                    if (showSplash) {
                        SplashScreen(onDone = {
                            splashShownThisProcess = true
                            showSplash = false
                        })
                    }
                }
                PinPromptDialog()
                SpeakerOptionsDialog()
                DoctorDialog()
                // One dialog at a time: the update offer waits its turn.
                if (!PermissionPrompt()) UpdateDialog()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAutoCastIntent(intent)
    }

    private fun handleAutoCastIntent(intent: Intent?) {
        val q = intent?.getStringExtra(EXTRA_AUTO_CAST)?.trim()
        if (!q.isNullOrEmpty()) {
            pendingAutoCast = q
            autoCastDeadlineMs = System.currentTimeMillis() + 20_000
            LogBus.log("[ui] automation cast request: '$q'")
        }
    }

    /** Resolve a pending automation cast once discovery (or the
     *  remembered last speaker) can match the query. */
    private fun resolvePendingAutoCast() {
        val q = pendingAutoCast ?: return
        if (System.currentTimeMillis() > autoCastDeadlineMs) {
            LogBus.log("[ui] automation cast: '$q' not found in time")
            pendingAutoCast = null
            return
        }
        // Prefer a live discovery match over the remembered
        // speaker (1.3.18, issue #11): the remembered address may
        // be stale after a DHCP move; beginCast re-resolves either
        // way, but the live object is the proven endpoint.
        val live = airplaySpeakers + dlnaSpeakers + castSpeakers
        val match = live.firstOrNull { AutomationIntents.matches(it, q) }
            ?: lastSpeaker?.takeIf { AutomationIntents.matches(it, q) }
        if (match != null) {
            pendingAutoCast = null
            LogBus.log("[ui] automation cast -> '${match.name}'")
            beginCast(match)
        }
    }

    private fun refreshProtocolPrefs() {
        val all = airplaySpeakers + dlnaSpeakers + castSpeakers + activeSpeakers
        if (all.isEmpty()) return
        val m = HashMap<String, ProtocolPref>()
        val paired = HashMap<String, Boolean>()
        for (sp in all) {
            m[sp.key] = Prefs.protocolPref(this, sp)
            paired[sp.key] = sp.kind == SpeakerKind.AIRPLAY &&
                Prefs.credentialsFor(this, sp) != null
        }
        if (m != protocolPrefs) protocolPrefs = m
        if (paired != pairings) pairings = paired
    }

    // ------------------------------------------------------------------
    // Update checker (1.3.0): stable GitHub releases only; test
    // pre-releases are never offered (UpdateCheck owns the rule).
    // ------------------------------------------------------------------

    private fun maybeCheckUpdates(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - Prefs.lastUpdateCheckMs(this) < 24 * 60 * 60 * 1000L) {
            return
        }
        Prefs.saveLastUpdateCheckMs(this, now)
        if (force) updateStatus = "Checking…"
        thread(name = "airvia-update-check", isDaemon = true) {
            try {
                val conn = URL(UpdateCheck.RELEASES_API)
                    .openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "Airvia")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val json = conn.inputStream.bufferedReader().readText()
                val releases = UpdateCheck.parseReleases(json)
                val curTag = "v" + (try {
                    packageManager.getPackageInfo(packageName, 0).versionName
                } catch (_: Exception) {
                    null
                } ?: "1.3.0")
                val offer = UpdateCheck.findUpdate(curTag, releases)
                runOnUiThread {
                    if (offer != null) {
                        updateOffer = offer
                        updateStatus = "${offer.tag} is available"
                    } else if (force) {
                        updateStatus = "You're on the latest stable version."
                    }
                }
            } catch (e: Exception) {
                if (force) {
                    runOnUiThread {
                        updateStatus = "Couldn't check (no connection?)"
                    }
                }
                LogBus.log("[ui] update check failed: ${e.message}")
            }
        }
    }

    private val keyRecheck = object : Runnable {
        private var tries = 0
        override fun run() {
            if (VolumeKeyService.connected) {
                tries = 0
                keyServiceEnabled = true
                keyServiceStuck = false
            } else if (++tries < 4) {
                window.decorView.postDelayed(this, 1500)
            } else {
                tries = 0
            }
        }
    }

    private fun refreshKeyState() {
        val listed = VolumeKeyService.isEnabled(this)
        keyServiceEnabled = listed && VolumeKeyService.connected
        keyServiceStuck = listed && !VolumeKeyService.connected
        batteryExempt = VolumeKeyService.isBatteryExempt(this)
        // The system may still be binding right after launch: re-check once.
        window.decorView.removeCallbacks(keyRecheck)
        if (keyServiceStuck) window.decorView.postDelayed(keyRecheck, 1500)
        keyLeakAt = Prefs.keyLeakAt(this)
        keyRoutedAt = Prefs.keyRoutedAt(this)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIF) {
            notificationsEnabled = areNotificationsEnabled()
            awaitingNotifPopup = false
        }
    }

    private fun areNotificationsEnabled(): Boolean =
        getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()

    /**
     * First launch only: say which permissions are off and offer the way to
     * the Settings tab. Returns true while the dialog is showing.
     */
    @Composable
    private fun PermissionPrompt(): Boolean {
        if (permissionPromptDone || showSplash || awaitingNotifPopup) return false
        val missing = missingPermissions(
            volumeState(keyServiceEnabled, keyServiceStuck),
            background = batteryExempt,
            notifications = notificationsEnabled,
            access = metaAccessGranted,
        )
        val done = {
            permissionPromptDone = true
            Prefs.savePermissionPromptDone(this)
        }
        if (missing.isEmpty()) {
            LaunchedEffect(Unit) { done() }
            return false
        }
        AlertDialog(
            onDismissRequest = done,
            title = { Text(SettingsText.settings_prompt_title) },
            text = {
                Text(
                    SettingsText.settings_prompt_text + "\n" +
                        missing.joinToString("") { "\n•  $it" },
                )
            },
            confirmButton = {
                Button(onClick = {
                    done()
                    tab = 2
                    showLogs = false
                    showApps = false
                }) { Text(SettingsText.settings_prompt_open) }
            },
            dismissButton = {
                TextButton(onClick = done) { Text(SettingsText.settings_prompt_later) }
            },
        )
        return true
    }

    @Composable
    private fun UpdateDialog() {
        val offer = updateOffer ?: return
        AlertDialog(
            onDismissRequest = { updateOffer = null },
            title = { Text("Update available") },
            text = {
                Text(
                    "${offer.name} is on GitHub. Airvia never installs " +
                        "anything itself — the release page has the APK.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    try {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                android.net.Uri.parse(offer.url),
                            ),
                        )
                    } catch (_: Exception) {
                    }
                    updateOffer = null
                }) { Text("Open release page") }
            },
            dismissButton = {
                TextButton(onClick = { updateOffer = null }) { Text("Later") }
            },
        )
    }

    override fun onResume() {
        super.onResume()
        // 1.3.15 diagnostics (round-2 research §7.1): log foreground
        // transitions so the next tester log shows exactly when the
        // user is in Airvia vs another app — no reconstruction.
        LogBus.log("[app] foreground")
        beginScanWindow()
        lastSpeaker = Prefs.lastSpeaker(this)
        metaAccessGranted = NowPlaying.accessGranted(this)
        notificationsEnabled = areNotificationsEnabled()
        refreshKeyState()
        discovery?.start()
        mainHandler.removeCallbacks(zeroResultsRecheck)
        mainHandler.postDelayed(zeroResultsRecheck, 6000)
        runDlnaScan()
        runCastScan()
    }

    override fun onPause() {
        // 1.3.15 diagnostics (round-2 research §7.1): see onResume.
        LogBus.log("[app] background")
        scanning = false
        mainHandler.removeCallbacks(scanWindowEnd)
        mainHandler.removeCallbacks(zeroResultsRecheck)
        discovery?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        CastEngine.removeListener(engineListener)
        super.onDestroy()
    }

    /** Per-speaker status for every listed speaker (merges live state,
     *  the engine's remembered last result, reconnect and PIN prompt). */
    private fun computeStatuses(): Map<String, SpeakerStatus> {
        return (airplaySpeakers + dlnaSpeakers + castSpeakers).associate { sp ->
            val live = when (sessionStates[sp.key]) {
                CastEngine.State.CONNECTING -> LiveState.CONNECTING
                CastEngine.State.STREAMING -> LiveState.STREAMING
                CastEngine.State.ERROR -> LiveState.ERROR
                else -> LiveState.NONE
            }
            sp.key to StatusResolver.resolve(
                live = live,
                sticky = CastEngine.lastStatusFor(sp),
                reconnecting = CastEngine.isReconnecting(sp),
                pinPrompt = pinPromptSpeaker == sp.name,
            )
        }
    }

    private fun syncFromEngine() {
        castState = CastEngine.state
        castError = CastEngine.lastError
        sleepMinutes = CastEngine.sleepMinutes
        sleepRemainingMin = CastEngine.sleepRemainingMinutes()
        val sessions = CastEngine.snapshot()
        activeSpeakers = sessions.map { it.speaker }
        sessionStates = sessions.associate { it.speaker.key to it.state }
        sessionVolumes = sessions.associate { it.speaker.key to it.volumePct }
        sessionProtocols = sessions.associate { it.speaker.key to it.protocol }
        sessionMuted = sessions.associate { it.speaker.key to it.muted }
        audible = CastEngine.isAudible
        speakerStatuses = computeStatuses()
    }

    /**
     * Speakers the lip-sync sliders cover (1.3.17, issue #8):
     * discovered AirPlay speakers plus any currently casting (so a
     * slider never vanishes mid-cast when discovery drops the
     * speaker), deduped by key, name-sorted.
     */
    private fun lipSyncSpeakers(): List<Speaker> =
        (airplaySpeakers + activeSpeakers)
            .filter { it.kind == SpeakerKind.AIRPLAY }
            .distinctBy { it.key }
            .sortedBy { it.name.lowercase() }

    /** Reload persisted lip-sync values for the Tune tab sliders. */
    private fun refreshLipSyncValues() {
        val speakers = lipSyncSpeakers()
        if (speakers.isEmpty()) return
        val loaded = speakers.associate { it.key to Prefs.lipSyncMs(this, it) }
        if (loaded != lipSyncValues) lipSyncValues = loaded
    }

    // ------------------------------------------------------------------
    // Extra discovery: DLNA (SSDP) + Chromecast (Cast SDK, if present)
    // ------------------------------------------------------------------

    private fun runDlnaScan() {
        if (!dlnaScanRunning.compareAndSet(false, true)) return
        thread(name = "airvia-dlna-scan", isDaemon = true) {
            try {
                val devices = Dlna.discover(4000)
                dlnaSpeakers = devices.map { dev ->
                    val loc = try {
                        URL(dev.location)
                    } catch (_: Exception) {
                        null
                    }
                    Speaker(
                        dev.name,
                        loc?.host ?: "",
                        loc?.port ?: 80,
                    ).apply {
                        kind = SpeakerKind.DLNA
                        dlna = dev
                    }
                }
                if (devices.isNotEmpty()) {
                    LogBus.log("[discover] DLNA: ${devices.joinToString { it.name }}")
                }
            } catch (e: Exception) {
                LogBus.log("[discover] DLNA scan failed: ${e.message}")
            } finally {
                dlnaScanRunning.set(false)
            }
        }
    }

    private fun runCastScan() {
        if (!castScanRunning.compareAndSet(false, true)) return
        thread(name = "airvia-cast-scan", isDaemon = true) {
            try {
                val cls = Class.forName("com.opus.airvia.cast.CastIntegration")
                val method = cls.getMethod("discover", Context::class.java)
                @Suppress("UNCHECKED_CAST")
                val found = method.invoke(null, this@MainActivity) as? List<Speaker>
                if (found != null) castSpeakers = found
            } catch (_: ClassNotFoundException) {
                // Cast SDK not in this build.
            } catch (e: Exception) {
                LogBus.log("[discover] Chromecast scan failed: ${e.message}")
            } finally {
                castScanRunning.set(false)
            }
        }
    }

    private fun loadInstalledApps() {
        thread(name = "airvia-apps", isDaemon = true) {
            try {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val pm = packageManager
                val infos = pm.queryIntentActivities(intent, 0)
                val seen = HashSet<String>()
                val apps = ArrayList<AppEntry>()
                for (info in infos) {
                    val pkg = info.activityInfo.packageName
                    if (pkg == packageName || !seen.add(pkg)) continue
                    val label = try {
                        info.loadLabel(pm).toString()
                    } catch (_: Exception) {
                        pkg
                    }
                    apps.add(AppEntry(pkg, label))
                }
                apps.sortBy { it.label.lowercase() }
                installedApps = apps
            } catch (e: Exception) {
                LogBus.log("[ui] app list failed: ${e.message}")
            }
        }
    }

    // ------------------------------------------------------------------
    // UI shell
    // ------------------------------------------------------------------

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AirviaApp() {
        Scaffold(
            containerColor = if (themeMode == ThemeMode.GLASS) {
                Color.Transparent
            } else {
                MaterialTheme.colorScheme.background
            },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            "Airvia",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0; showLogs = false; showApps = false },
                        icon = { SpeakerIcon() },
                        label = { Text("Cast") },
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1; showLogs = false; showApps = false },
                        icon = { TuneIcon() },
                        label = { Text("Tune") },
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = {
                            tab = 2
                            showLogs = false
                            showApps = false
                            metaAccessGranted = NowPlaying.accessGranted(this@MainActivity)
                            refreshKeyState()
                        },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        label = { Text("Settings") },
                    )
                }
            },
        ) { inner ->
            Box(Modifier.padding(inner)) {
                androidx.activity.compose.BackHandler(enabled = (showLogs || showApps) && tab == 2) {
                    showLogs = false
                    showApps = false
                }
                when (tab) {
                    0 -> CastScreen(
                        castState = castState,
                        activeSpeakers = activeSpeakers,
                        castError = castError,
                        sessionStates = sessionStates,
                        sessionVolumes = sessionVolumes,
                        sessionProtocols = sessionProtocols,
                        speakers = airplaySpeakers + dlnaSpeakers + castSpeakers,
                        scanning = scanning,
                        hostInput = hostInput,
                        portInput = portInput,
                        onHostChange = { hostInput = it },
                        onPortChange = { portInput = it },
                        onCast = { beginCast(it) },
                        onPairWithPin = { sp -> pairWithPin(sp) },
                        protocolPrefs = protocolPrefs,
                        pairings = pairings,
                        devMode = devMode,
                        audible = audible,
                        statuses = speakerStatuses,
                        onForgetPairing = { sp ->
                            Prefs.forgetCredentials(this@MainActivity, sp)
                            refreshProtocolPrefs()
                        },
                        onProtocolPref = { sp, pref ->
                            Prefs.saveProtocolPref(this@MainActivity, sp, pref)
                            refreshProtocolPrefs()
                            LogBus.log(
                                "[ui] connection for '${sp.name}': $pref " +
                                    "(applies on next connect)",
                            )
                        },
                        onSpeakerOptions = { sp ->
                            val prof = Prefs.profileFor(this@MainActivity, sp)
                            optGains = prof.eqGains.copyOf()
                            optPreamp = prof.eqPreampDb
                            optDelayMs = prof.delayMs
                            optMaxVol = prof.maxVolumePct
                            optGentle = prof.gentleStart
                            optionsSpeaker = sp
                        },
                        onDoctor = { sp ->
                            doctorSteps = emptyList()
                            doctorSpeaker = sp
                        },
                        onStopSpeaker = { sp ->
                            CastEngine.stopSpeaker(sp)
                            syncFromEngine()
                        },
                        onStopAll = { stopCasting() },
                        onRescan = {
                            beginScanWindow()
                            discovery?.stop()
                            discovery?.start()
                            runDlnaScan()
                            runCastScan()
                            LogBus.log("[ui] rescan")
                        },
                        onVolumeSpeaker = { sp, pct -> CastEngine.setVolume(sp, pct) },
                        mutedSpeakers = sessionMuted,
                        onMuteSpeaker = { sp ->
                            CastEngine.setMuted(sp, !CastEngine.isMuted(sp))
                            syncFromEngine()
                        },
                        lastSpeaker = lastSpeaker,
                        nowPlaying = nowPlaying,
                        sleepMinutes = sleepMinutes,
                        sleepRemainingMin = sleepRemainingMin,
                        onSleepTimer = { CastEngine.setSleepTimer(it); syncFromEngine() },
                    )
                    1 -> TuneScreen(
                        eqGains = eqGains,
                        eqPreamp = eqPreamp,
                        onEqChange = { gains, preamp ->
                            eqGains = gains
                            eqPreamp = preamp
                            Eq.apply(gains, preamp)
                            Prefs.saveEq(this@MainActivity, gains, preamp)
                        },
                        lipSyncSpeakers = lipSyncSpeakers(),
                        lipSyncValues = lipSyncValues,
                        onLipSyncChange = { sp, ms ->
                            val clamped = LipSync.clamp(ms)
                            lipSyncValues = lipSyncValues + (sp.key to clamped)
                            Prefs.saveLipSyncMs(this@MainActivity, sp, clamped)
                            CastEngine.setDelay(sp, clamped)
                        },
                    )
                    else -> if (showLogs && devMode) LogScreen(
                        lines = logLines,
                        onCopy = { copyLog() },
                        onShare = { shareLog() },
                        onClear = {
                            LogBus.clear()
                            logLines = emptyList()
                        },
                        onBack = { showLogs = false },
                    ) else if (showApps) AppCaptureScreen(
                        apps = installedApps,
                        selectedApps = selectedApps,
                        onToggleApp = { pkg, checked ->
                            val updated = selectedApps.toMutableSet()
                            if (checked) updated.add(pkg) else updated.remove(pkg)
                            selectedApps = updated
                            Prefs.saveCapturePackages(this@MainActivity, updated)
                        },
                        onCaptureAllApps = {
                            selectedApps = emptySet()
                            Prefs.saveCapturePackages(this@MainActivity, emptySet())
                        },
                        onBack = { showApps = false },
                    ) else SettingsScreen(
                        devMode = devMode,
                        onDevMode = { on ->
                            devMode = on
                            Prefs.saveDevMode(this@MainActivity, on)
                        },
                        onOpenLogs = {
                            logLines = LogBus.snapshot()
                            showLogs = true
                        },
                        metaAccessGranted = metaAccessGranted,
                        notificationsEnabled = notificationsEnabled,
                        onManageNotifications = {
                            try {
                                startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                                )
                            } catch (_: Exception) {
                            }
                        },
                        keyServiceEnabled = keyServiceEnabled,
                        keyServiceStuck = keyServiceStuck,
                        batteryExempt = batteryExempt,
                        onBatteryExempt = {
                            VolumeKeyService.requestBatteryExemption(this@MainActivity)
                        },
                        onBatteryRevoke = {
                            VolumeKeyService.openBatterySettings(this@MainActivity)
                        },
                        keyLeakAt = keyLeakAt,
                        keyRoutedAt = keyRoutedAt,
                        onOpenKeyService = {
                            VolumeKeyService.openAccessibilitySettings(this@MainActivity)
                        },
                        onResetKeyCheck = {
                            Prefs.clearKeyCheck(this@MainActivity)
                            refreshKeyState()
                            LogBus.log("[ui] volume-button detection reset")
                        },
                        placeholderEnabled = placeholderMeta,
                        onTogglePlaceholder = { enabled ->
                            placeholderMeta = enabled
                            Prefs.savePlaceholderMetadata(this@MainActivity, enabled)
                            LogBus.log(
                                "[ui] placeholder track info " +
                                    if (enabled) "on" else "off",
                            )
                        },
                        onGrantMetaAccess = {
                            try {
                                startActivity(
                                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                                )
                            } catch (_: Exception) {
                            }
                        },
                        selectedApps = selectedApps,
                        onOpenApps = { showApps = true },
                        onCaptureAllApps = {
                            selectedApps = emptySet()
                            Prefs.saveCapturePackages(this@MainActivity, emptySet())
                        },
                        themeMode = themeMode,
                        onThemeMode = { mode ->
                            themeMode = mode
                            Prefs.saveThemeMode(this@MainActivity, mode.name)
                        },
                        hiRes = hiRes,
                        onHiRes = { enabled ->
                            hiRes = enabled
                            Prefs.saveHiRes48k(this@MainActivity, enabled)
                            LogBus.log(
                                "[ui] hi-res 48 kHz " +
                                    if (enabled) "on (next cast)" else "off",
                            )
                        },
                        autoReconnect = autoReconnect,
                        onAutoReconnect = { enabled ->
                            autoReconnect = enabled
                            Prefs.saveAutoReconnect(this@MainActivity, enabled)
                        },
                        castFixEndZombie = castFixEndZombie,
                        onCastFixEndZombie = { enabled ->
                            castFixEndZombie = enabled
                            Prefs.saveCastFixEndZombie(this@MainActivity, enabled)
                        },
                        castFixWaitForClient = castFixWaitForClient,
                        onCastFixWaitForClient = { enabled ->
                            castFixWaitForClient = enabled
                            Prefs.saveCastFixWaitForClient(this@MainActivity, enabled)
                        },
                        castFixAsyncInit = castFixAsyncInit,
                        onCastFixAsyncInit = { enabled ->
                            castFixAsyncInit = enabled
                            Prefs.saveCastFixAsyncInit(this@MainActivity, enabled)
                        },
                        castFixDedupeByDeviceId = castFixDedupeByDeviceId,
                        onCastFixDedupeByDeviceId = { enabled ->
                            castFixDedupeByDeviceId = enabled
                            Prefs.saveCastFixDedupeByDeviceId(this@MainActivity, enabled)
                        },
                        castFixStandingDiscovery = castFixStandingDiscovery,
                        onCastFixStandingDiscovery = { enabled ->
                            castFixStandingDiscovery = enabled
                            Prefs.saveCastFixStandingDiscovery(this@MainActivity, enabled)
                        },
                        castFixMainHopTimeout = castFixMainHopTimeout,
                        onCastFixMainHopTimeout = { enabled ->
                            castFixMainHopTimeout = enabled
                            Prefs.saveCastFixMainHopTimeout(this@MainActivity, enabled)
                        },
                        ptpWatchdog = ptpWatchdog,
                        onPtpWatchdog = { enabled ->
                            ptpWatchdog = enabled
                            Prefs.savePtpWatchdog(this@MainActivity, enabled)
                        },
                        volumeReRank = volumeReRank,
                        onVolumeReRank = { enabled ->
                            volumeReRank = enabled
                            Prefs.saveVolumeReRank(this@MainActivity, enabled)
                        },
                        legacyAvrV2 = legacyAvrV2,
                        onLegacyAvrV2 = { enabled ->
                            legacyAvrV2 = enabled
                            Prefs.saveLegacyAvrV2(this@MainActivity, enabled)
                        },
                        followAddressChanges = followAddressChanges,
                        onFollowAddressChanges = { enabled ->
                            followAddressChanges = enabled
                            Prefs.saveFollowAddressChanges(
                                this@MainActivity, enabled,
                            )
                        },
                        updateStatus = updateStatus,
                        onCheckUpdates = { maybeCheckUpdates(force = true) },
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Speaker options (1.3.0): per-speaker EQ / delay / volume guard /
    // gentle start, persisted as a SpeakerProfile.
    // ------------------------------------------------------------------

    @Composable
    private fun SpeakerOptionsDialog() {
        val sp = optionsSpeaker ?: return
        AlertDialog(
            onDismissRequest = { optionsSpeaker = null },
            title = { Text("Speaker options — ${sp.name}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "Sound for this speaker only. EQ and gentle start " +
                            "apply to AirPlay; delay trims AirPlay lip-sync; " +
                            "the volume cap applies everywhere.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    for (band in 0 until DspProcessor.BAND_COUNT) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(
                                when (band) {
                                    0 -> "60 Hz"
                                    1 -> "230 Hz"
                                    2 -> "910 Hz"
                                    3 -> "3.6 kHz"
                                    else -> "14 kHz"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                modifier = Modifier.width(76.dp),
                            )
                            CenteredSlider(
                                value = optGains[band].toFloat(),
                                onValueChange = { v ->
                                    val g = optGains.copyOf()
                                    g[band] = v.toDouble()
                                    optGains = g
                                },
                                valueRange = -12f..12f,
                                step = 1f,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                (if (optGains[band] > 0) "+" else "") +
                                    "%.0f".format(optGains[band]),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                modifier = Modifier.width(36.dp),
                            )
                        }
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            "Delay",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            modifier = Modifier.width(76.dp),
                        )
                        // Continuous, snapping to 10 ms (no 100 tick marks).
                        Slider(
                            value = optDelayMs.toFloat(),
                            onValueChange = { optDelayMs = (it / 10f).roundToInt() * 10 },
                            valueRange = 0f..1000f,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .semantics {
                                    contentDescription = "Delay"
                                    stateDescription = "$optDelayMs milliseconds"
                                },
                        )
                        Text(
                            "$optDelayMs ms",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            modifier = Modifier.width(52.dp),
                        )
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            "Max vol",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            modifier = Modifier.width(76.dp),
                        )
                        Slider(
                            value = optMaxVol.toFloat(),
                            onValueChange = { optMaxVol = (it / 5f).roundToInt() * 5 },
                            valueRange = 10f..100f,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .semantics {
                                    contentDescription = "Maximum volume"
                                    stateDescription = "$optMaxVol percent"
                                },
                        )
                        Text(
                            "$optMaxVol%",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            modifier = Modifier.width(52.dp),
                        )
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(
                            checked = optGentle,
                            onCheckedChange = { optGentle = it },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Gentle start (fade in over ~1 second)",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val profile = SpeakerProfile(
                        eqGains = optGains.copyOf(),
                        eqPreampDb = optPreamp,
                        delayMs = optDelayMs,
                        maxVolumePct = optMaxVol,
                        gentleStart = optGentle,
                    )
                    Prefs.saveProfile(this@MainActivity, sp, profile)
                    CastEngine.applyProfile(sp, profile)
                    LogBus.log("[ui] profile saved for '${sp.name}'")
                    optionsSpeaker = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { optionsSpeaker = null }) { Text("Cancel") }
            },
        )
    }

    // ------------------------------------------------------------------
    // Speaker Doctor (1.3.0): stepwise checks + L/R test tones.
    // ------------------------------------------------------------------

    @Composable
    private fun DoctorDialog() {
        val sp = doctorSpeaker ?: return
        LaunchedEffect(sp) {
            if (!doctorRunning && doctorSteps.isEmpty()) {
                doctorRunning = true
                thread(name = "airvia-doctor", isDaemon = true) {
                    val steps = SpeakerDoctor.run(sp)
                    runOnUiThread {
                        doctorSteps = steps
                        doctorRunning = false
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { if (!doctorRunning) doctorSpeaker = null },
            title = { Text("Speaker Doctor — ${sp.name}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    if (doctorRunning) {
                        Text("Running checks… listen for a tone in the left, then the right channel.")
                    } else {
                        Text(DoctorReport.render(doctorSteps))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { shareLog() },
                    enabled = !doctorRunning,
                ) { Text("Share diagnostics") }
            },
            dismissButton = {
                TextButton(
                    onClick = { doctorSpeaker = null },
                    enabled = !doctorRunning,
                ) { Text("Close") }
            },
        )
    }

    // ------------------------------------------------------------------
    // HAP PIN prompt: the engine blocks on PinRequestBus while a
    // receiver (Apple TV, Mac) waits for its on-screen code to be
    // entered here. Shown over whatever tab is active.
    // ------------------------------------------------------------------

    @Composable
    private fun PinPromptDialog() {
        val speakerName = pinPromptSpeaker ?: return
        // 1.3.16 (issue #13): the RAOP Digest prompt must not reuse
        // the HAP copy — nothing is paired and nothing is remembered
        // for RAOP; the code is used for this session only.
        val isRaop = pinPromptPurpose == PinRequestBus.PinPurpose.RAOP
        AlertDialog(
            onDismissRequest = { PinRequestBus.submit(null) },
            title = { Text("Enter the code on $speakerName") },
            text = {
                Column {
                    Text(
                        if (isRaop) {
                            "$speakerName is showing a code. Enter it " +
                                "here to play audio on it. The code is " +
                                "used for this session only and is not saved."
                        } else {
                            "$speakerName is showing a pairing code. Enter it " +
                                "here to pair — you only do this once; Airvia " +
                                "remembers the pairing."
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pinText,
                        onValueChange = { v ->
                            pinText = v.filter { it.isDigit() }.take(8)
                        },
                        label = { Text("Code") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                        ),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { PinRequestBus.submit(pinText.ifBlank { null }) },
                    enabled = pinText.length >= 4,
                ) { Text(if (isRaop) "Play" else "Pair") }
            },
            dismissButton = {
                TextButton(onClick = { PinRequestBus.submit(null) }) { Text("Cancel") }
            },
        )
    }

    // ------------------------------------------------------------------
    // Cast flow: (first cast) permission -> consent -> foreground service;
    // further speakers ride the already-running capture, no new consent.
    // ------------------------------------------------------------------

    /**
     * Heal the reconnect card against live discovery (1.3.18,
     * issue #11 A2): if the remembered speaker resolves to a live
     * entry at a different address (DHCP move), replace + persist
     * it so "Jump back in" shows the live address before any tap —
     * and so automation direct-start, which has no discovery
     * snapshot, is healed once the UI has run post-move.
     */
    private fun healLastSpeaker(found: List<Speaker>) {
        if (!Prefs.followAddressChanges(this)) return
        val remembered = lastSpeaker ?: return
        val live = resolveLiveSpeaker(remembered, found)
        if (live === remembered) return
        val moved = live.host != remembered.host || live.port != remembered.port
        val identityGained =
            (remembered.deviceId == null && live.deviceId != null) ||
                (remembered.pi == null && live.pi != null)
        if (!moved && !identityGained) return
        if (moved) {
            LogBus.log(
                "[ui] remembered '${remembered.name}' moved " +
                    "${remembered.host} -> ${live.host} " +
                    "(deviceid ${live.deviceId}) — using live address",
            )
        }
        lastSpeaker = live
        Prefs.saveLastSpeaker(this, live)
    }

    /**
     * Resolve a tapped/remembered speaker to its live discovery
     * object (1.3.18, issue #11 A2), filling any field the live
     * entry lacks from the tapped one. Toggle OFF keeps today's
     * behaviour exactly (the 1.3.12/1.3.13 et/features copy).
     */
    private fun resolveForCast(sp: Speaker): Speaker {
        if (!Prefs.followAddressChanges(this) ||
            sp.kind != SpeakerKind.AIRPLAY
        ) {
            // 1.3.12 (issue #11): re-resolve `et` from the live
            // discovery snapshot when the speaker's is null — a
            // remembered speaker saved before `et` was persisted
            // would otherwise miss the RAOP MFi auth-setup gate.
            if (sp.et == null && sp.raopEt == null) {
                val live = airplaySpeakers.firstOrNull {
                    it.key == sp.key || (it.host == sp.host && it.name == sp.name)
                }
                if (live != null) {
                    sp.et = live.et
                    sp.raopEt = live.raopEt
                    if (live.raopPort != null) sp.raopPort = live.raopPort
                }
            }
            // 1.3.13: same re-resolve for `features`/`model`.
            if (sp.features == null || sp.model == null ||
                sp.pw == null || sp.sf == null || sp.flags == null
            ) {
                val live = airplaySpeakers.firstOrNull {
                    it.key == sp.key || (it.host == sp.host && it.name == sp.name)
                }
                if (live != null) {
                    if (sp.features == null) sp.features = live.features
                    if (sp.model == null) sp.model = live.model
                    if (sp.pw == null) sp.pw = live.pw
                    if (sp.sf == null) sp.sf = live.sf
                    if (sp.flags == null) sp.flags = live.flags
                }
            }
            return sp
        }
        val live = resolveLiveSpeaker(sp, airplaySpeakers)
        if (live === sp) return sp
        // Fill gaps on the live object from the tapped one (a
        // remembered speaker may carry et/features the freshest
        // resolve has not re-captured yet).
        if (live.et == null) live.et = sp.et
        if (live.raopEt == null) live.raopEt = sp.raopEt
        if (live.raopPort == null) live.raopPort = sp.raopPort
        if (live.features == null) live.features = sp.features
        if (live.model == null) live.model = sp.model
        if (live.pw == null) live.pw = sp.pw
        if (live.sf == null) live.sf = sp.sf
        if (live.flags == null) live.flags = sp.flags
        if (live.deviceId == null) live.deviceId = sp.deviceId
        if (live.pi == null) live.pi = sp.pi
        if (live.host != sp.host || live.port != sp.port) {
            LogBus.log(
                "[ui] '${sp.name}' moved ${sp.host} -> ${live.host} " +
                    "(deviceid ${live.deviceId}) — using live address",
            )
            Prefs.saveLastSpeaker(this, live)
            if (lastSpeaker?.name == sp.name) lastSpeaker = live
        }
        return live
    }

    private fun beginCast(tapped: Speaker) {
        val sp = resolveForCast(tapped)
        if (CastEngine.sessionFor(sp) != null) return
        CastEngine.clearStatus(sp)
        if (CastEngine.hasLiveSource) {
            try {
                startService(CastService.startIntent(this, 0, null, sp))
            } catch (e: Exception) {
                LogBus.log("[ui] add speaker failed: ${e.message}")
            }
            return
        }
        pendingSpeaker = sp
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            recordPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        requestCaptureConsent()
    }

    /**
     * Long-press "Pair with PIN": force the HAP PIN pairing flow for
     * this speaker on its next connect (for receivers that accept the
     * regular pairing silently but never play — e.g. a Mac).
     */
    private fun pairWithPin(tapped: Speaker) {
        val sp = resolveForCast(tapped)
        CastEngine.requestForcePin(sp)
        if (CastEngine.sessionFor(sp) != null) {
            CastEngine.stopSpeaker(sp)
        }
        LogBus.log("[ui] PIN pairing requested for '${sp.name}'")
        beginCast(sp)
    }

    private fun requestCaptureConsent() {
        val sp = pendingSpeaker ?: return
        LogBus.log("[ui] casting to '${sp.name}' — approve the capture prompt")
        val mpm = getSystemService(MediaProjectionManager::class.java)
        captureLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun stopCasting() {
        try {
            startService(CastService.stopIntent(this))
        } catch (_: Exception) {
        }
        CastEngine.stopAll()
        syncFromEngine()
    }

    // ------------------------------------------------------------------
    // Volume keys in the foreground step every speaker together
    // ------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) && CastEngine.isActive
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val delta = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) 5 else -5
                CastEngine.stepAllVolumes(delta)
                syncFromEngine()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------------
    // Log actions
    // ------------------------------------------------------------------

    private fun logText(): String = Diagnostics.bundle(this)

    private fun copyLog() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("airvia-log", logText()))
        LogBus.log("[ui] log copied")
    }

    private fun shareLog() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, logText())
        }
        startActivity(Intent.createChooser(send, "Share Airvia diagnostics"))
    }
}
