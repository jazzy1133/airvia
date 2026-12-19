package com.opus.airvia

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque

/** An AirPlay receiver found on the local network. */
data class Speaker(val name: String, val host: String, val port: Int) {
    /** Which sender stack drives this speaker. */
    var kind: SpeakerKind = SpeakerKind.AIRPLAY

    /** RAOP TXT `et` encryption modes (AirPlay discovery), when known. */
    var et: String? = null

    /**
     * mDNS TXT `deviceid` of the receiver, when advertised (AirPlay
     * services carry it). Stable across IP changes, so persistent HAP
     * pairing credentials are keyed by it when present.
     */
    var deviceId: String? = null

    /**
     * mDNS TXT `pi` (pairing identity), when advertised (1.3.18,
     * issue #11): fallback identity for address re-resolution on
     * receivers whose `_airplay` TXT lacks `deviceid`. Matching
     * only — never key material (adopting it into [pairKey] would
     * change existing store keys; that is Phase B territory).
     */
    var pi: String? = null

    /**
     * mDNS TXT `features` (`ft`) of the `_airplay._tcp` service, when
     * advertised ("0xLOW,0xHIGH"). Gates the AP2 auth-setup step
     * (feature bit 26, 1.3.13) and is read at connect time — NOT
     * persisted per session beyond the remembered-speaker store, like
     * `et` (see Prefs.saveLastSpeaker).
     */
    var features: String? = null

    /** mDNS TXT `model` (`am`) of the receiver, when advertised (e.g. "AirPort10,115"). */
    var model: String? = null

    /**
     * mDNS TXT `pw` / `sf` / `flags` (1.3.19, issue #13 round 2):
     * captured for route-log diagnostics ONLY — clone TXT is a
     * static template (Prowise advertises pw=0/sf=0x4 yet 401s),
     * so these never gate routing, prompting, or pairing.
     */
    var pw: String? = null
    var sf: String? = null
    var flags: String? = null

    /** Stable key for the persistent-pairing credential store. */
    val pairKey: String
        get() = deviceId?.takeIf { it.isNotBlank() } ?: "$name|$host"

    /**
     * Port of the same device's `_raop._tcp` service when it differs from
     * [port] (split-service receivers like Kodi/LibreELEC advertise AirPlay
     * and RAOP on different ports). The RAOP failover must target this port;
     * null means RAOP lives on [port] itself (Apple receivers, RAOP-only
     * devices).
     */
    var raopPort: Int? = null

    /** `et` modes taken from the `_raop._tcp` TXT, when a sibling exists. */
    var raopEt: String? = null

    /** Discovery-internal: this raw entry came from `_raop._tcp`. */
    var isRaopService: Boolean = false

    /** DLNA control endpoints (kind == DLNA). */
    var dlna: com.opus.airvia.dlna.Dlna.DlnaDevice? = null

    /** Chromecast MediaRouter route id (kind == CHROMECAST). */
    var castRouteId: String? = null

    /**
     * Stable Cast device id (`CastDevice.getDeviceId()`, kind ==
     * CHROMECAST). Unlike the route id, which is per-(provider,
     * descriptor) and changes across discovery cycles, the device id
     * identifies the physical device — it is the dedupe/match key for
     * Chromecast speakers (1.3.9, issue #9: one device appeared twice
     * because two Cast routes share it). Carried across the service
     * Intent by SpeakerWire, like castRouteId.
     */
    var castDeviceId: String? = null

    /** Stable identity used for session maps and per-speaker prefs. */
    val key: String
        get() = when (kind) {
            SpeakerKind.DLNA -> "DLNA|${dlna?.udn ?: "$host:$port"}"
            SpeakerKind.CHROMECAST -> "CHROMECAST|${castRouteId ?: name}"
            SpeakerKind.AIRPLAY -> "AIRPLAY|$host:$port"
        }
}

enum class SpeakerKind { AIRPLAY, DLNA, CHROMECAST }

/**
 * NSD discovery of AirPlay receivers (`_raop._tcp` and `_airplay._tcp`).
 * Raw services are keyed by endpoint; the published list merges the two
 * services of one physical device (same host + cleaned name) into a
 * single [Speaker] whose [Speaker.port] is the AirPlay endpoint and
 * whose [Speaker.raopPort] remembers the RAOP endpoint when it differs
 * (Kodi/LibreELEC: AirPlay on one port, RAOP on another — the RAOP
 * failover breaks if it reuses the AirPlay port). Resolves services one
 * at a time (NSD resolves are not parallel-safe on older Android),
 * preferring the clean `_airplay` display name over the `MAC@Name` form
 * `_raop` uses.
 *
 * First-launch robustness (1.3.1, issue #5): a browse that fails to
 * START (the classic cold-process / Wi-Fi warm-up NSD failure) is
 * retried with backoff instead of leaving the app browse-less until
 * the next resume, and a network-available event re-kicks the browse
 * (rate-limited) — first launch behaves like later launches. The
 * merge/dedup logic is untouched by any of this.
 */
class SpeakerDiscovery(
    context: Context,
    /**
     * "Follow speaker address changes" Tune toggle (1.3.18, issue
     * #11 Phase A): covers moved-device eviction + deviceId merge
     * grouping here, and the live re-resolve swap in MainActivity.
     * Default ON; read per publish/resolve so one flip bisects a
     * regression without a rebuild. Declared before [onChanged]
     * so trailing-lambda call sites still bind to it.
     */
    private val followAddressChanges: () -> Boolean = { true },
    private val onChanged: (List<Speaker>) -> Unit,
) {
    private val app = context.applicationContext
    private val nsd = app.getSystemService(NsdManager::class.java)
    private val wifi = app.getSystemService(WifiManager::class.java)
    private var multicastLock: WifiManager.MulticastLock? = null

    private val byEndpoint = LinkedHashMap<String, Speaker>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    @Volatile
    private var resolving = false
    private var running = false
    private val handler = Handler(Looper.getMainLooper())

    // One listener instance per service type (NSD rejects reusing a
    // single listener for two simultaneous discoveries), tracked per
    // type so a failed browse can be retried on its own (1.3.1).
    private val activeListeners = HashMap<String, NsdManager.DiscoveryListener>()
    private val startAttempts = HashMap<String, Int>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkKickMs = 0L

    private fun makeListener(type: String) = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            synchronized(resolveQueue) { resolveQueue.add(info) }
            resolveNext()
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            val lostIsRaop = info.serviceType?.contains("_raop") == true
            synchronized(byEndpoint) {
                // 1.3.18 (issue #11 A3): filter by service type as
                // well as name, so a late lost event for the old
                // address of one service cannot evict the fresh
                // sibling entry (or a same-name speaker's other
                // service). Toggle OFF keeps today's name-only rule.
                val gone = byEndpoint.values.filter {
                    serviceLostMatches(
                        it, cleanName(info.serviceName), lostIsRaop,
                        followAddressChanges(),
                    )
                }
                gone.forEach { byEndpoint.remove(endpoint(it.host, it.port)) }
                if (gone.isNotEmpty()) publish()
            }
        }

        override fun onDiscoveryStarted(t: String) {
            startAttempts.remove(t)
            LogBus.log("[discover] browsing $t")
        }

        override fun onDiscoveryStopped(type: String) {}
        override fun onStartDiscoveryFailed(t: String, code: Int) {
            LogBus.log("[discover] start failed for $t: $code")
            // A failed start used to leave the app with NO browse
            // until the next stop/start cycle — the first-launch
            // "no speakers until I type the IP" failure (1.3.1).
            if (activeListeners[t] === this) activeListeners.remove(t)
            scheduleBrowseRetry(t)
        }

        override fun onStopDiscoveryFailed(type: String, code: Int) {}
    }

    fun start() {
        if (running) return
        running = true
        try {
            multicastLock = wifi.createMulticastLock("airvia-nsd").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
        startBrowsing()
        registerNetworkCallback()
    }

    private fun startBrowsing() {
        for (type in SERVICE_TYPES) startBrowseType(type)
    }

    private fun startBrowseType(type: String) {
        if (!running) return
        if (activeListeners.containsKey(type)) return
        try {
            val listener = makeListener(type)
            activeListeners[type] = listener
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            LogBus.log("[discover] cannot browse $type: ${e.message}")
            activeListeners.remove(type)
            scheduleBrowseRetry(type)
        }
    }

    /** Retry a browse that failed to start: 1.5 s, then 4 s, max 3. */
    private fun scheduleBrowseRetry(type: String) {
        if (!running) return
        val attempt = (startAttempts[type] ?: 0) + 1
        if (attempt > MAX_START_RETRIES) {
            LogBus.log("[discover] giving up browsing $type after retries")
            return
        }
        startAttempts[type] = attempt
        handler.postDelayed({ startBrowseType(type) }, if (attempt == 1) 1500L else 4000L)
    }

    /**
     * Stop the current browses and start fresh ones, KEEPING the
     * multicast lock held (releasing/reacquiring it mid-restart is
     * its own source of missed first packets). Used by the network
     * callback, by the UI's zero-results re-check, and by Rescan.
     */
    fun restartBrowse() {
        if (!running) return
        stopBrowsing()
        startAttempts.clear()
        startBrowsing()
    }

    private fun stopBrowsing() {
        for ((_, listener) in activeListeners) {
            try {
                nsd.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
        }
        activeListeners.clear()
    }

    /**
     * A network arriving after we started (first launch on a still-
     * connecting Wi-Fi is the textbook case) re-kicks the browse.
     * registerDefaultNetworkCallback reports the current network
     * immediately, which doubles as a warm-up re-browse ~1.5 s after
     * every start. Rate-limited to one kick per 10 s.
     */
    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!running) return
                val now = System.currentTimeMillis()
                if (now - lastNetworkKickMs < 10_000L) return
                lastNetworkKickMs = now
                handler.postDelayed({
                    if (running) {
                        LogBus.log("[discover] network available — re-browsing")
                        restartBrowse()
                    }
                }, 1500L)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            app.getSystemService(ConnectivityManager::class.java)
                ?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        unregisterNetworkCallback()
        stopBrowsing()
        try {
            multicastLock?.release()
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    private companion object {
        val SERVICE_TYPES = listOf("_raop._tcp", "_airplay._tcp")
        const val MAX_START_RETRIES = 3
    }

    private fun resolveNext() {
        val next: NsdServiceInfo
        synchronized(resolveQueue) {
            if (resolving) return
            next = resolveQueue.poll() ?: return
            resolving = true
        }
        try {
            @Suppress("DEPRECATION")
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) {
                    resolving = false
                    val host = info.host?.hostAddress
                    if (host != null) {
                        val name = cleanName(info.serviceName)
                        val key = endpoint(host, info.port)
                        val isRaop = info.serviceType?.contains("_raop") == true
                        val et = try {
                            info.attributes["et"]?.toString(Charsets.UTF_8)
                        } catch (_: Exception) {
                            null
                        }
                        val deviceId = try {
                            info.attributes["deviceid"]?.toString(Charsets.UTF_8)
                        } catch (_: Exception) {
                            null
                        }
                        // 1.3.13: `features` (`ft`, else `features`) and
                        // `model` (`am`) gate the AP2 auth-setup step
                        // (feature bit 26 / AirPort10,115) at connect
                        // time. Same capture pattern as `et`/`deviceid`.
                        val features = try {
                            info.attributes["ft"]?.toString(Charsets.UTF_8)
                                ?: info.attributes["features"]?.toString(Charsets.UTF_8)
                        } catch (_: Exception) {
                            null
                        }
                        val model = try {
                            info.attributes["am"]?.toString(Charsets.UTF_8)
                                ?: info.attributes["model"]?.toString(Charsets.UTF_8)
                        } catch (_: Exception) {
                            null
                        }
                        // 1.3.18 (issue #11 A1): `pi` pairing identity,
                        // fallback match key for address re-resolution.
                        val pi = try {
                            info.attributes["pi"]?.toString(Charsets.UTF_8)
                        } catch (_: Exception) {
                            null
                        }
                        // 1.3.19 (issue #13): pw/sf/flags for the
                        // route log only — never a gate (clone TXT
                        // contradicts the wire: pw=0 yet 401).
                        fun txt(key: String): String? = try {
                            info.attributes[key]?.toString(Charsets.UTF_8)
                        } catch (_: Exception) {
                            null
                        }
                        val pw = txt("pw")
                        val sf = txt("sf")
                        val flags = txt("flags")
                        synchronized(byEndpoint) {
                            val existing = byEndpoint[key]
                            // Prefer the name without the "MAC@" prefix.
                            val entry: Speaker
                            if (existing == null || existing.name.contains("@")) {
                                entry = Speaker(name, host, info.port).apply {
                                    this.et = et
                                    this.deviceId = deviceId
                                    this.pi = pi
                                    this.features = features
                                    this.model = model
                                    this.pw = pw
                                    this.sf = sf
                                    this.flags = flags
                                    this.isRaopService = isRaop
                                }
                                byEndpoint[key] = entry
                            } else {
                                entry = existing
                                if (existing.et == null && et != null) {
                                    existing.et = et
                                }
                                if (existing.deviceId == null && deviceId != null) {
                                    existing.deviceId = deviceId
                                }
                                if (existing.pi == null && pi != null) {
                                    existing.pi = pi
                                }
                                if (existing.features == null && features != null) {
                                    existing.features = features
                                }
                                if (existing.model == null && model != null) {
                                    existing.model = model
                                }
                                if (existing.pw == null && pw != null) {
                                    existing.pw = pw
                                }
                                if (existing.sf == null && sf != null) {
                                    existing.sf = sf
                                }
                                if (existing.flags == null && flags != null) {
                                    existing.flags = flags
                                }
                                // Re-put so LinkedHashMap order tracks
                                // resolve freshness (1.3.18, issue #11
                                // A3): last = freshest, which the
                                // merge prefers for duplicates.
                                byEndpoint.remove(key)
                                byEndpoint[key] = existing
                            }
                            // Moved-device eviction (1.3.18, issue
                            // #11 A3): the same deviceId at a
                            // different host is the stale entry of a
                            // DHCP move — balupton's Roam .29 -> .67
                            // and his mini .10/.20 duplicates.
                            val evicted = evictMovedDevice(
                                byEndpoint, entry, followAddressChanges(),
                            )
                            for (stale in evicted) {
                                LogBus.log(
                                    "[discover] '${stale.name}' moved " +
                                        "${stale.host} -> ${entry.host} " +
                                        "(deviceid ${entry.deviceId}) — " +
                                        "evicting stale entry",
                                )
                            }
                            publish()
                        }
                        // 1.3.11, issue #11: log the whole TXT record —
                        // the Roam's `et` was unknown from the old log
                        // because only `et`/`deviceid` were captured.
                        LogBus.log(
                            "[discover] '$name' @ $host:${info.port} " +
                                "txt=${formatTxtRecord(info.attributes)}",
                        )
                    }
                    resolveNext()
                }

                override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                    resolving = false
                    resolveNext()
                }
            })
        } catch (_: Exception) {
            resolving = false
            resolveNext()
        }
    }

    private fun publish() {
        val raw = synchronized(byEndpoint) { byEndpoint.values.toList() }
        onChanged(mergeDeviceSpeakers(raw, followAddressChanges()))
    }

    private fun endpoint(host: String, port: Int) = "$host:$port"

    private fun cleanName(raw: String): String =
        if (raw.contains("@")) raw.substringAfterLast("@").trim() else raw.trim()
}

/**
 * One-line rendering of an mDNS TXT record for diagnostics (1.3.11,
 * issue #11). Values are UTF-8 decoded and capped at 64 chars so one
 * chatty record can't flood the log. Pure — unit-tested.
 */
internal fun formatTxtRecord(attributes: Map<String, ByteArray>): String {
    if (attributes.isEmpty()) return "{}"
    return attributes.entries.joinToString(", ", "{", "}") { (k, v) ->
        "$k=${String(v, Charsets.UTF_8).take(64)}"
    }
}

/**
 * Merge the raw `_airplay._tcp` / `_raop._tcp` entries of one physical
 * device (same host + cleaned display name) into a single [Speaker]:
 * the AirPlay entry is primary ([Speaker.port] is the AP2 target), and
 * a RAOP sibling on a different port is remembered in
 * [Speaker.raopPort] / [Speaker.raopEt] so the RAOP failover can aim at
 * the right endpoint. Devices advertising only one service pass through
 * unchanged. First-seen device order is preserved.
 *
 * 1.3.18 (issue #11 A3): with [followAddressChanges] on, entries
 * carrying a `deviceId` group by that identity instead of host+name,
 * so raw duplicates of a moved device that survive eviction still
 * publish once, preferring the most recently resolved entry (raw
 * order tracks resolve freshness — see the re-put in resolveNext).
 * A RAOP sibling only contributes [Speaker.raopPort] when it sits on
 * the primary's host (split-service); a stale sibling at the old
 * address must not aim the failover at a port on the new host.
 */
internal fun mergeDeviceSpeakers(
    raw: List<Speaker>,
    followAddressChanges: Boolean = true,
): List<Speaker> {
    val groups = LinkedHashMap<String, MutableList<Speaker>>()
    for (sp in raw) {
        val id = sp.deviceId?.takeIf { it.isNotBlank() }
        val key = if (followAddressChanges && id != null) {
            "id:${id.lowercase()}"
        } else {
            "${sp.host.lowercase()}|${sp.name.lowercase()}"
        }
        groups.getOrPut(key) { ArrayList() }.add(sp)
    }
    val out = ArrayList<Speaker>(groups.size)
    for (group in groups.values) {
        // Freshest entry wins when following address changes (raw
        // order = resolve order); otherwise first-seen, as before.
        val airplay = if (followAddressChanges) {
            group.lastOrNull { !it.isRaopService }
        } else {
            group.firstOrNull { !it.isRaopService }
        }
        val primary = airplay ?: if (followAddressChanges) {
            group.lastOrNull { it.isRaopService }
        } else {
            group.firstOrNull { it.isRaopService }
        } ?: continue
        // RAOP sibling: prefer one on the primary's host (the real
        // split-service endpoint), freshest first.
        val raops = group.filter { it.isRaopService }
        val raop = raops.lastOrNull { it.host == primary.host }
            ?: if (followAddressChanges) raops.lastOrNull() else raops.firstOrNull()
        val merged = Speaker(primary.name, primary.host, primary.port)
        merged.kind = primary.kind
        merged.et = primary.et ?: raop?.et
        merged.deviceId = primary.deviceId ?: raop?.deviceId
        merged.pi = primary.pi ?: raop?.pi
        merged.features = primary.features ?: raop?.features
        merged.model = primary.model ?: raop?.model
        merged.pw = primary.pw ?: raop?.pw
        merged.sf = primary.sf ?: raop?.sf
        merged.flags = primary.flags ?: raop?.flags
        merged.isRaopService = primary.isRaopService
        if (airplay != null && raop != null && raop.host == primary.host &&
            raop.port != primary.port
        ) {
            merged.raopPort = raop.port
            merged.raopEt = raop.et
        }
        out.add(merged)
    }
    return out
}

/**
 * Live re-resolve swap (1.3.18, issue #11 A2): return the LIVE
 * discovery object for the speaker the user tapped / the remembered
 * reconnect card, so a DHCP move since it was saved cannot strand
 * the connect on a dead address (balupton: card held .29, discovery
 * had the Roam at .67 all session). Returns the live object itself,
 * never a mutated copy of [sp]; returns [sp] unchanged when no live
 * entry provably is the same device. Match order:
 *  (a) non-blank `deviceId` equal (case-insensitive);
 *  (b) non-blank `pi` equal;
 *  (c) exact host+name (today's behaviour);
 *  (d) unique-name rescue for pre-fix remembered speakers (no
 *      deviceId/pi stored): exactly one live AirPlay speaker with
 *      that name and a compatible model (both null or equal) —
 *      this heals balupton's stored speaker on the first fixed
 *      build.
 * Guards: a manual-IP speaker (`name == host`) is never swapped
 * (intentionally literal); never swap across kinds; an ambiguous
 * name (≥2 live) dials as tapped. Pure — unit-tested.
 */
internal fun resolveLiveSpeaker(sp: Speaker, live: List<Speaker>): Speaker {
    if (sp.kind != SpeakerKind.AIRPLAY) return sp
    if (sp.name == sp.host) return sp
    val candidates = live.filter { it.kind == sp.kind }
    sp.deviceId?.takeIf { it.isNotBlank() }?.let { id ->
        candidates.firstOrNull {
            it.deviceId?.equals(id, ignoreCase = true) == true
        }?.let { return it }
    }
    sp.pi?.takeIf { it.isNotBlank() }?.let { pi ->
        candidates.firstOrNull {
            it.pi?.equals(pi, ignoreCase = true) == true
        }?.let { return it }
    }
    candidates.firstOrNull {
        it.host.equals(sp.host, ignoreCase = true) && it.name == sp.name
    }?.let { return it }
    val sameName = candidates.filter { it.name.equals(sp.name, ignoreCase = true) }
    if (sameName.size == 1) {
        val only = sameName[0]
        val modelOk = (sp.model == null && only.model == null) ||
            (sp.model != null && only.model != null &&
                sp.model.equals(only.model, ignoreCase = true))
        if (modelOk) return only
    }
    return sp
}

/**
 * Moved-device eviction (1.3.18, issue #11 A3): when a service
 * resolves carrying a `deviceId`, evict stale [byEndpoint] entries
 * of the same device at a DIFFERENT host (the DHCP-move duplicate:
 * balupton-mini .10/.20). Same host on a different port is
 * split-service (Kodi) and is kept. A same-name RAOP sibling with
 * no deviceId at a different host is the moved device's other
 * service and is evicted too (a same-name different device at the
 * old host is the accepted, logged risk). No deviceId on the
 * resolved entry, or the toggle off, evicts nothing — no-deviceId
 * entries are never evicted by this rule. Returns the evicted
 * entries for logging. Pure over the map — unit-tested.
 */
internal fun evictMovedDevice(
    byEndpoint: LinkedHashMap<String, Speaker>,
    resolved: Speaker,
    followAddressChanges: Boolean,
): List<Speaker> {
    if (!followAddressChanges) return emptyList()
    val id = resolved.deviceId?.takeIf { it.isNotBlank() } ?: return emptyList()
    val resolvedKey = "${resolved.host}:${resolved.port}"
    val stale = byEndpoint.entries.filter { (key, entry) ->
        if (key == resolvedKey) return@filter false
        if (entry.host.equals(resolved.host, ignoreCase = true)) {
            return@filter false
        }
        val entryId = entry.deviceId?.takeIf { it.isNotBlank() }
        when {
            entryId != null -> entryId.equals(id, ignoreCase = true)
            // RAOP sibling of the moved device at its old address.
            !resolved.isRaopService && entry.isRaopService &&
                entry.name.equals(resolved.name, ignoreCase = true) -> true
            else -> false
        }
    }
    stale.forEach { byEndpoint.remove(it.key) }
    return stale.map { it.value }
}

/**
 * `onServiceLost` match predicate (1.3.18, issue #11 A3): with
 * address-following on, a lost event only evicts entries of the
 * same service type, so a late lost for one service cannot evict
 * the fresh sibling. Toggle off keeps today's name-only rule.
 * Pure — unit-tested.
 */
internal fun serviceLostMatches(
    entry: Speaker,
    cleanName: String,
    lostIsRaopService: Boolean,
    followAddressChanges: Boolean,
): Boolean =
    entry.name == cleanName &&
        (!followAddressChanges || entry.isRaopService == lostIsRaopService)
