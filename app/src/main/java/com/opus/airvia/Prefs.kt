package com.opus.airvia

import android.content.Context
import com.opus.airvia.ap2.HapPairing
import java.security.SecureRandom
import java.util.UUID

/** Small SharedPreferences store: per-speaker volume + last speaker. */
object Prefs {
    private const val FILE = "airvia"

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun volumeFor(ctx: Context, sp: Speaker): Int? {
        val key = "vol:${sp.key}"
        return if (prefs(ctx).contains(key)) prefs(ctx).getInt(key, 100) else null
    }

    fun saveVolume(ctx: Context, sp: Speaker, pct: Int) {
        prefs(ctx).edit().putInt("vol:${sp.key}", pct).apply()
    }

    // --- Per-speaker lip-sync trim (1.3.17, issue #8) -------------------
    // Bipolar ±500 ms sync-mapping offset, keyed like the volume
    // store. 0 (the default, and what an absent key reads as) is
    // today's behaviour exactly. See LipSync for the mechanism; this
    // is separate from the speaker-profile delay line.

    fun lipSyncMs(ctx: Context, sp: Speaker): Int =
        LipSync.clamp(prefs(ctx).getInt("lipsync:${sp.key}", 0))

    fun saveLipSyncMs(ctx: Context, sp: Speaker, ms: Int) {
        prefs(ctx).edit().putInt("lipsync:${sp.key}", LipSync.clamp(ms)).apply()
    }

    fun saveLastSpeaker(ctx: Context, sp: Speaker) {
        val e = prefs(ctx).edit()
            .putString("last_name", sp.name)
            .putString("last_host", sp.host)
            .putInt("last_port", sp.port)
        // Split-service RAOP endpoint (Kodi/LibreELEC): the reconnect
        // card rebuilds the speaker from these prefs, so the RAOP
        // failover target must be persisted with it (issue #2).
        if (sp.raopPort != null) e.putInt("last_raop_port", sp.raopPort!!)
        else e.remove("last_raop_port")
        if (sp.raopEt != null) e.putString("last_raop_et", sp.raopEt)
        else e.remove("last_raop_et")
        // 1.3.12 (issue #11): `et` itself was never persisted, so a
        // remembered speaker rebuilt with et=null silently skipped the
        // RAOP MFi auth-setup gate on every reconnect/automation cast
        // (balupton logs 3–4: two attempts, RSA then clear, no
        // auth-setup at all). Persist it like raopEt.
        if (sp.et != null) e.putString("last_et", sp.et)
        else e.remove("last_et")
        // 1.3.13: `features`/`model` gate the AP2 auth-setup step the
        // same way — a remembered speaker without them silently skips
        // it on every reconnect cast. Persist them like `et`.
        if (sp.features != null) e.putString("last_features", sp.features)
        else e.remove("last_features")
        if (sp.model != null) e.putString("last_model", sp.model)
        else e.remove("last_model")
        // 1.3.18 (issue #11 A1): `deviceId` was the one discovery
        // field never persisted, so the remembered speaker could
        // not be matched against live discovery after a DHCP move
        // (balupton's reconnect card dialed the dead .29 forever)
        // and its pairKey degraded to name|host, orphaning pairing
        // stores on exactly that path. Persist it, plus `pi` as
        // the fallback identity, like et/features/model.
        if (sp.deviceId != null) e.putString("last_device_id", sp.deviceId)
        else e.remove("last_device_id")
        if (sp.pi != null) e.putString("last_pi", sp.pi)
        else e.remove("last_pi")
        // 1.3.19 (issue #13): pw/sf/flags route-log diagnostics,
        // persisted like et/features so a reconnect cast logs the
        // same line. Never gated on.
        if (sp.pw != null) e.putString("last_pw", sp.pw)
        else e.remove("last_pw")
        if (sp.sf != null) e.putString("last_sf", sp.sf)
        else e.remove("last_sf")
        if (sp.flags != null) e.putString("last_flags", sp.flags)
        else e.remove("last_flags")
        e.apply()
    }

    fun lastSpeaker(ctx: Context): Speaker? {
        val p = prefs(ctx)
        val host = p.getString("last_host", null) ?: return null
        val sp = Speaker(
            p.getString("last_name", host) ?: host,
            host,
            p.getInt("last_port", 7000),
        )
        if (p.contains("last_raop_port")) {
            sp.raopPort = p.getInt("last_raop_port", 0).takeIf { it > 0 }
        }
        sp.raopEt = p.getString("last_raop_et", null)
        sp.et = p.getString("last_et", null)
        sp.features = p.getString("last_features", null)
        sp.model = p.getString("last_model", null)
        sp.deviceId = p.getString("last_device_id", null)
        sp.pi = p.getString("last_pi", null)
        sp.pw = p.getString("last_pw", null)
        sp.sf = p.getString("last_sf", null)
        sp.flags = p.getString("last_flags", null)
        return sp
    }

    // --- Follow speaker address changes (1.3.18, issue #11) -------------
    // Live re-resolve swap + moved-device eviction (Phase A). Default
    // ON; exposed in the Tune tab so a regression bisects in one flip
    // without a rebuild. Identity persistence (A1) and the error path
    // (A4) are unconditional — they cannot regress a working connect.

    fun followAddressChanges(ctx: Context): Boolean =
        prefs(ctx).getBoolean("follow_address_changes", true)

    fun saveFollowAddressChanges(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("follow_address_changes", enabled).apply()
    }

    // --- Learned NTP-rejection → PTP forcing (1.3.13) -------------------
    // Hosts that rejected an NTP session SETUP with 4xx while
    // advertising feature bit 41. Persisted like the `et` fix in
    // 1.3.12: the decision is made from GET /info every session, so
    // without persistence the learning would evaporate on the next
    // connect — the exact bug class this release sweeps for.

    /** Hosts (by IP/hostname) for which PTP is forced. */
    fun ptpForcedHosts(ctx: Context): Set<String> =
        prefs(ctx).getStringSet("ptp_forced_hosts", emptySet())?.toSet() ?: emptySet()

    fun savePtpForcedHost(ctx: Context, host: String) {
        val p = prefs(ctx)
        val cur = p.getStringSet("ptp_forced_hosts", emptySet())?.toMutableSet() ?: mutableSetOf()
        if (cur.add(host)) {
            p.edit().putStringSet("ptp_forced_hosts", cur).apply()
        }
    }

    fun removePtpForcedHost(ctx: Context, host: String) {
        val p = prefs(ctx)
        val cur = p.getStringSet("ptp_forced_hosts", emptySet())?.toMutableSet() ?: mutableSetOf()
        if (cur.remove(host)) {
            p.edit().putStringSet("ptp_forced_hosts", cur).apply()
        }
    }

    // --- Mid-session PTP watchdog (1.3.13) --------------------------------
    // Master switch for the PTP → NTP → RAOP fallback ladder. Default
    // ON; exposed in the Tune tab so a failing Sonos build can be
    // bisected one flip at a time without a rebuild.

    fun ptpWatchdog(ctx: Context): Boolean =
        prefs(ctx).getBoolean("ptp_watchdog", true)

    fun savePtpWatchdog(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("ptp_watchdog", enabled).apply()
    }

    // --- Volume-session re-rank (1.3.15, issue #11 round 3) ------------
    // Re-bump Airvia's remote-volume session to the top of the system
    // session stack (back-to-back PAUSED→PLAYING) while a foreign app
    // is playing. Default ON; exposed in the Tune tab like the PTP
    // watchdog so a failing build can be bisected one flip at a time
    // without a rebuild.

    fun volumeReRank(ctx: Context): Boolean =
        prefs(ctx).getBoolean("volume_rerank", true)

    fun saveVolumeReRank(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("volume_rerank", enabled).apply()
    }

    // --- Legacy AVR session v2 (1.3.20, issue #14 round 3) -------------
    // Three-attempt ladder for the exact legacy MFi AVR gate
    // (Denon AVR-X1000 class). Default ON; exposed in the Tune tab
    // ("Legacy AVR session v2") so the trial can be bisected one
    // flip at a time — OFF is exact 1.3.19 behaviour.

    fun legacyAvrV2(ctx: Context): Boolean =
        prefs(ctx).getBoolean("legacy_avr_v2", true)

    fun saveLegacyAvrV2(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("legacy_avr_v2", enabled).apply()
    }

    // --- EQ ------------------------------------------------------------

    fun eqGains(ctx: Context): DoubleArray {
        val raw = prefs(ctx).getString("eq_gains", null)
            ?: return DoubleArray(DspProcessor.BAND_COUNT)
        val parts = raw.split(",")
        if (parts.size != DspProcessor.BAND_COUNT) {
            return DoubleArray(DspProcessor.BAND_COUNT)
        }
        return DoubleArray(DspProcessor.BAND_COUNT) {
            parts[it].toDoubleOrNull() ?: 0.0
        }
    }

    fun eqPreamp(ctx: Context): Double =
        prefs(ctx).getFloat("eq_preamp", 0f).toDouble()

    fun saveEq(ctx: Context, gains: DoubleArray, preampDb: Double) {
        prefs(ctx).edit()
            .putString("eq_gains", gains.joinToString(","))
            .putFloat("eq_preamp", preampDb.toFloat())
            .apply()
    }

    /** Load the persisted EQ into the live processor. */
    fun loadEq(ctx: Context) {
        Eq.apply(eqGains(ctx), eqPreamp(ctx))
    }

    // --- Per-app capture -------------------------------------------------

    /** Packages chosen for per-app capture; empty = capture all apps. */
    fun capturePackages(ctx: Context): Set<String> =
        prefs(ctx).getStringSet("capture_packages", emptySet()) ?: emptySet()

    fun saveCapturePackages(ctx: Context, packages: Set<String>) {
        prefs(ctx).edit().putStringSet("capture_packages", packages).apply()
    }

    // --- Phone silencer (stream volume saved before zeroing) -------------

    /** STREAM_MUSIC index saved by [PhoneSilencer] before it zeroed it. */
    fun silencerSaved(ctx: Context): Int? {
        val p = prefs(ctx)
        return if (p.contains("silencer_saved")) p.getInt("silencer_saved", 0) else null
    }

    fun setSilencerSaved(ctx: Context, index: Int) {
        prefs(ctx).edit().putInt("silencer_saved", index).apply()
    }

    fun clearSilencerSaved(ctx: Context) {
        prefs(ctx).edit().remove("silencer_saved").apply()
    }

    // --- HAP persistent pairing (PIN pairing, issue #3) ----------------

    /**
     * Our long-term controller identity for HAP pairing: one Ed25519
     * keypair (32-byte seed) + a UUID identifier, generated once and
     * reused for every receiver (pyatv parity). Plain SharedPreferences,
     * like everything else here — EncryptedSharedPreferences is avoided
     * project-wide for Oppo/ColorOS Keystore risk.
     */
    fun controllerIdentity(ctx: Context): HapPairing.ControllerIdentity {
        val p = prefs(ctx)
        val seedHex = p.getString("hap_seed", null)
        val id = p.getString("hap_id", null)
        if (seedHex != null && id != null) {
            val seed = runCatching { TlvHex.decode(seedHex) }.getOrNull()
            if (seed != null && seed.size == 32) {
                return HapPairing.ControllerIdentity(seed, id)
            }
        }
        val seed = ByteArray(32)
        SecureRandom().nextBytes(seed)
        val newId = UUID.randomUUID().toString()
        p.edit()
            .putString("hap_seed", TlvHex.encode(seed))
            .putString("hap_id", newId)
            .apply()
        return HapPairing.ControllerIdentity(seed, newId)
    }

    /** Stored pairing for one receiver, or null when never PIN-paired. */
    fun credentialsFor(ctx: Context, sp: Speaker): HapPairing.PairCredentials? {
        val raw = prefs(ctx).getString("paircred:${sp.pairKey}", null) ?: return null
        return HapPairing.PairCredentials.parse(raw)
    }

    fun saveCredentials(ctx: Context, sp: Speaker, creds: HapPairing.PairCredentials) {
        prefs(ctx).edit()
            .putString("paircred:${sp.pairKey}", creds.toStoredString())
            .apply()
    }

    fun forgetCredentials(ctx: Context, sp: Speaker) {
        // Clearing the pairing resets the whole receiver relationship
        // — including a remembered placeholder refusal (1.3.1).
        prefs(ctx).edit()
            .remove("paircred:${sp.pairKey}")
            .remove("phrefused:${sp.pairKey}")
            .apply()
    }

    // --- Placeholder refusal memory (1.3.1, issue #5) -------------------

    /**
     * This receiver answered 400 to the placeholder track info once
     * (some Apple TVs refuse what a HomePod accepts) — never offer it
     * again until the pairing is cleared. Keyed like the credentials.
     */
    fun placeholderRefused(ctx: Context, sp: Speaker): Boolean =
        prefs(ctx).getBoolean("phrefused:${sp.pairKey}", false)

    fun savePlaceholderRefused(ctx: Context, sp: Speaker) {
        prefs(ctx).edit().putBoolean("phrefused:${sp.pairKey}", true).apply()
    }

    // --- Per-speaker mute (1.3.2, issue #5) -------------------------------

    /**
     * One-tap mute state for one speaker: whether it is silenced and
     * the level unmute restores. Keyed like the pairing store. The
     * remembered volume key reads 0 while muted (mute's send passes
     * the volume saver) — the pre-mute level lives here, never
     * clobbered by that.
     */
    fun muteStateFor(ctx: Context, sp: Speaker): MuteState? {
        val p = prefs(ctx)
        if (!p.contains("mute:${sp.key}")) return null
        return MuteState(
            muted = p.getBoolean("mute:${sp.key}", false),
            preMuteLevel = p.getInt("mutelevel:${sp.key}", 100),
        )
    }

    fun saveMuteState(ctx: Context, sp: Speaker, state: MuteState) {
        prefs(ctx).edit()
            .putBoolean("mute:${sp.key}", state.muted)
            .putInt("mutelevel:${sp.key}", state.preMuteLevel)
            .apply()
    }

    // --- Placeholder now-playing metadata --------------------------------

    /**
     * When an app provides no track info, show "Airvia" (+ the app logo)
     * as the track info on AirPlay receivers instead of a blank player.
     * Default ON.
     */
    fun placeholderMetadata(ctx: Context): Boolean =
        prefs(ctx).getBoolean("placeholder_metadata", true)

    fun savePlaceholderMetadata(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("placeholder_metadata", enabled).apply()
    }

    // --- Appearance (1.3.0) ------------------------------------------------

    /** Theme mode: SYSTEM / LIGHT / DARK / GLASS (ThemeMode names). */
    fun themeMode(ctx: Context): String =
        prefs(ctx).getString("theme_mode", "SYSTEM") ?: "SYSTEM"

    fun saveThemeMode(ctx: Context, mode: String) {
        prefs(ctx).edit().putString("theme_mode", mode).apply()
    }

    // --- Hi-res 48 kHz mode (1.3.0) -----------------------------------------

    /**
     * Run the capture pipeline at the native 48 kHz instead of
     * resampling to 44.1 kHz (AP2 negotiates sr=48000; RAOP consumers
     * are resampled back down — RAOP's wire format never changes).
     * Default OFF; applies when the pipeline next starts.
     */
    fun hiRes48k(ctx: Context): Boolean =
        prefs(ctx).getBoolean("hires_48k", false)

    fun saveHiRes48k(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("hires_48k", enabled).apply()
    }

    // --- Volume-key fallback (issue #5) -------------------------------

    /** When the volume keys were last seen to MISS Airvia's session on
     *  this phone (epoch ms), 0 = never. Makes the fallback take over
     *  from the first key of later casts. */
    fun keyLeakAt(ctx: Context): Long = prefs(ctx).getLong("key_leak_at", 0L)

    fun saveKeyLeak(ctx: Context) {
        prefs(ctx).edit()
            .putLong("key_leak_at", System.currentTimeMillis())
            .apply()
    }

    /** When a key was last seen to REACH Airvia's session (epoch ms). */
    fun keyRoutedAt(ctx: Context): Long = prefs(ctx).getLong("key_routed_at", 0L)

    fun saveKeyRouted(ctx: Context) {
        prefs(ctx).edit().putLong("key_routed_at", System.currentTimeMillis()).apply()
    }

    /** "Reset": forget what was learned about this phone. */
    fun clearKeyCheck(ctx: Context) {
        prefs(ctx).edit()
            .remove("key_leak_at")
            .remove("key_leak_source")
            .remove("key_routed_at")
            .apply()
    }

    // --- Auto-reconnect (1.3.0) ----------------------------------------------

    /** Reconnect speakers whose session dropped unexpectedly while the
     *  capture pipeline is alive. Default ON. */
    fun autoReconnect(ctx: Context): Boolean =
        prefs(ctx).getBoolean("auto_reconnect", true)

    fun saveAutoReconnect(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("auto_reconnect", enabled).apply()
    }

    // --- Developer mode (user/dev UI split) -----------------------------------

    /** Developer mode shows IPs, protocol detail, Connect-by-IP, Speaker
     *  Doctor and the log. Default off: the simple user UI. */
    fun devMode(ctx: Context): Boolean =
        prefs(ctx).getBoolean("dev_mode", false)

    fun saveDevMode(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("dev_mode", on).apply()
    }

    /** The one-time "some permissions are off" dialog has had its turn. */
    fun permissionPromptDone(ctx: Context): Boolean =
        prefs(ctx).getBoolean("permission_prompt_done", false)

    fun savePermissionPromptDone(ctx: Context) {
        prefs(ctx).edit().putBoolean("permission_prompt_done", true).apply()
    }

    // --- Cast fix toggles (1.3.9, issue #9) -----------------------------------
    // One kill switch per fix (see cast/CastSessionLogic.Toggles); all
    // ON by default, exposed in the Tune tab so a failing build can be
    // bisected one flip at a time without a rebuild. Fix 3 (stage
    // logging) is unconditional and has no toggle.

    fun castFixEndZombie(ctx: Context): Boolean =
        prefs(ctx).getBoolean("cast_fix_end_zombie", true)

    fun saveCastFixEndZombie(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("cast_fix_end_zombie", enabled).apply()
    }

    fun castFixWaitForClient(ctx: Context): Boolean =
        prefs(ctx).getBoolean("cast_fix_wait_client", true)

    fun saveCastFixWaitForClient(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("cast_fix_wait_client", enabled).apply()
    }

    fun castFixAsyncInit(ctx: Context): Boolean =
        prefs(ctx).getBoolean("cast_fix_async_init", true)

    fun saveCastFixAsyncInit(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("cast_fix_async_init", enabled).apply()
    }

    fun castFixDedupeByDeviceId(ctx: Context): Boolean =
        prefs(ctx).getBoolean("cast_fix_dedupe_device", true)

    fun saveCastFixDedupeByDeviceId(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("cast_fix_dedupe_device", enabled).apply()
    }

    fun castFixStandingDiscovery(ctx: Context): Boolean =
        prefs(ctx).getBoolean("cast_fix_standing_discovery", true)

    fun saveCastFixStandingDiscovery(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("cast_fix_standing_discovery", enabled).apply()
    }

    fun castFixMainHopTimeout(ctx: Context): Boolean =
        prefs(ctx).getBoolean("cast_fix_main_hop_timeout", true)

    fun saveCastFixMainHopTimeout(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("cast_fix_main_hop_timeout", enabled).apply()
    }

    // --- Per-speaker profiles (1.3.0) -----------------------------------------

    fun profileFor(ctx: Context, sp: Speaker): SpeakerProfile =
        SpeakerProfile.decode(prefs(ctx).getString("profile:${sp.key}", null))

    fun saveProfile(ctx: Context, sp: Speaker, profile: SpeakerProfile) {
        prefs(ctx).edit()
            .putString("profile:${sp.key}", profile.encode())
            .apply()
    }

    // --- Protocol routing (1.3.0, issue #2 follow-up) ---------------------------

    /** User's per-speaker protocol choice, keyed like the pairing store. */
    fun protocolPref(ctx: Context, sp: Speaker): ProtocolPref {
        val raw = prefs(ctx).getString("protopref:${sp.pairKey}", null)
        return runCatching { ProtocolPref.valueOf(raw ?: "AUTO") }
            .getOrDefault(ProtocolPref.AUTO)
    }

    fun saveProtocolPref(ctx: Context, sp: Speaker, pref: ProtocolPref) {
        prefs(ctx).edit()
            .putString("protopref:${sp.pairKey}", pref.name)
            .apply()
    }

    /** The protocol that last streamed successfully to this speaker. */
    fun learnedProtocol(ctx: Context, sp: Speaker): AirProtocol? {
        val raw = prefs(ctx).getString("proto:${sp.pairKey}", null)
            ?: return null
        return runCatching { AirProtocol.valueOf(raw) }.getOrNull()
    }

    fun saveLearnedProtocol(ctx: Context, sp: Speaker, proto: AirProtocol) {
        prefs(ctx).edit()
            .putString("proto:${sp.pairKey}", proto.name)
            .apply()
    }

    // --- Update checker (1.3.0) --------------------------------------------------

    fun lastUpdateCheckMs(ctx: Context): Long =
        prefs(ctx).getLong("update_check_ms", 0L)

    fun saveLastUpdateCheckMs(ctx: Context, ms: Long) {
        prefs(ctx).edit().putLong("update_check_ms", ms).apply()
    }
}

/** Tiny hex codec for stored key material (Prefs-local). */
private object TlvHex {
    fun encode(b: ByteArray): String = buildString(b.size * 2) {
        for (x in b) append("%02x".format(x))
    }

    fun decode(s: String): ByteArray {
        require(s.length % 2 == 0) { "odd hex length" }
        return ByteArray(s.length / 2) { i ->
            s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
