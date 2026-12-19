package com.opus.airvia

import com.opus.airvia.dlna.Dlna

/**
 * Pure speaker <-> key/value codec behind [CastService]'s Intent extras.
 *
 * The UI thread holds the merged [Speaker] objects published by
 * [SpeakerDiscovery], but a cast crosses into [CastService] through an
 * Intent, so the speaker is flattened to extras on one side and rebuilt
 * on the other. Keeping that flatten/rebuild here (instead of inline in
 * the service) makes the round-trip JVM-testable — and load-bearing:
 * any [Speaker] field missing from this codec silently reverts to its
 * default on the far side (this is exactly how the 1.2.4 RAOP failover
 * lost [Speaker.raopPort]: the merge set it, the Intent dropped it, and
 * `CastEngine.runRaop` fell back to the AirPlay port).
 */
internal object SpeakerWire {
    const val KEY_HOST = "host"
    const val KEY_PORT = "port"
    const val KEY_NAME = "name"
    const val KEY_KIND = "kind"
    const val KEY_ET = "et"
    const val KEY_DEVICE_ID = "deviceId"
    const val KEY_PI = "pi"
    const val KEY_FEATURES = "features"
    const val KEY_MODEL = "model"
    const val KEY_PW = "pw"
    const val KEY_SF = "sf"
    const val KEY_FLAGS = "flags"
    const val KEY_RAOP_PORT = "raopPort"
    const val KEY_RAOP_ET = "raopEt"
    const val KEY_DLNA_UDN = "dlnaUdn"
    const val KEY_DLNA_LOCATION = "dlnaLocation"
    const val KEY_DLNA_AV = "dlnaAv"
    const val KEY_DLNA_RC = "dlnaRc"
    const val KEY_CAST_ROUTE = "castRoute"
    const val KEY_CAST_DEVICE = "castDeviceId"

    fun encode(sp: Speaker): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m[KEY_HOST] = sp.host
        m[KEY_PORT] = sp.port
        m[KEY_NAME] = sp.name
        m[KEY_KIND] = sp.kind.name
        m[KEY_ET] = sp.et
        // Pairing-credential key: without it the service-side speaker
        // falls back to name|host keying and stored HAP credentials
        // keyed by deviceid would never be found.
        m[KEY_DEVICE_ID] = sp.deviceId
        // Fallback identity for address re-resolution (1.3.18,
        // issue #11): rides the Intent like deviceId, or the
        // service-side speaker loses it exactly like the 1.2.4
        // raopPort loss.
        m[KEY_PI] = sp.pi
        // AP2 auth-setup gate (1.3.13): without these the service-side
        // speaker cannot tell a bit-26 receiver from any other, and the
        // gate silently never fires — the same loss class as the 1.2.4
        // raopPort and 1.3.12 `et` bugs.
        m[KEY_FEATURES] = sp.features
        m[KEY_MODEL] = sp.model
        // Route-log diagnostics only (1.3.19, issue #13): carried
        // so the service-side route line can show them; never gated.
        m[KEY_PW] = sp.pw
        m[KEY_SF] = sp.sf
        m[KEY_FLAGS] = sp.flags
        // Split-service RAOP endpoint (Kodi/LibreELEC): without these the
        // rebuilt speaker defaults them to null and the RAOP failover
        // dials the AirPlay port that just rejected it (issue #2).
        sp.raopPort?.let { m[KEY_RAOP_PORT] = it }
        sp.raopEt?.let { m[KEY_RAOP_ET] = it }
        sp.dlna?.let { d ->
            m[KEY_DLNA_UDN] = d.udn
            m[KEY_DLNA_LOCATION] = d.location
            m[KEY_DLNA_AV] = d.avTransportUrl
            m[KEY_DLNA_RC] = d.renderingControlUrl
        }
        m[KEY_CAST_ROUTE] = sp.castRouteId
        // Stable Cast device id (1.3.9): without it the service-side
        // speaker falls back to route-id/name matching and the dedupe
        // by device id cannot run on the far side.
        m[KEY_CAST_DEVICE] = sp.castDeviceId
        return m
    }

    fun decode(m: Map<String, Any?>): Speaker? {
        val host = m[KEY_HOST] as? String ?: return null
        val sp = Speaker(
            m[KEY_NAME] as? String ?: "Speaker",
            host,
            m[KEY_PORT] as? Int ?: 7000,
        )
        sp.kind = try {
            SpeakerKind.valueOf(m[KEY_KIND] as? String ?: "AIRPLAY")
        } catch (_: Exception) {
            SpeakerKind.AIRPLAY
        }
        sp.et = m[KEY_ET] as? String
        sp.deviceId = m[KEY_DEVICE_ID] as? String
        sp.pi = m[KEY_PI] as? String
        sp.features = m[KEY_FEATURES] as? String
        sp.model = m[KEY_MODEL] as? String
        sp.pw = m[KEY_PW] as? String
        sp.sf = m[KEY_SF] as? String
        sp.flags = m[KEY_FLAGS] as? String
        sp.raopPort = m[KEY_RAOP_PORT] as? Int
        sp.raopEt = m[KEY_RAOP_ET] as? String
        sp.castRouteId = m[KEY_CAST_ROUTE] as? String
        sp.castDeviceId = m[KEY_CAST_DEVICE] as? String
        val udn = m[KEY_DLNA_UDN] as? String
        val av = m[KEY_DLNA_AV] as? String
        if (udn != null && av != null) {
            sp.dlna = Dlna.DlnaDevice(
                udn = udn,
                name = sp.name,
                location = m[KEY_DLNA_LOCATION] as? String ?: "",
                avTransportUrl = av,
                renderingControlUrl = m[KEY_DLNA_RC] as? String,
            )
        }
        return sp
    }
}
