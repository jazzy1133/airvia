package com.opus.airvia

import com.opus.airvia.dlna.Dlna
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for the speaker round-trip across the CastService
 * Intent boundary (SpeakerWire.encode -> decode) — the object
 * CastEngine actually receives.
 *
 * Regression for issue #2's second half: the 1.2.4 discovery merge set
 * Speaker.raopPort correctly and the UI showed one merged device, but
 * the RAOP failover still dialed the AirPlay port, because the Intent
 * extras that carry the speaker from the UI into CastService (and back
 * out via speakerFromIntent) had no raopPort/raopEt — the rebuilt
 * Speaker defaulted them to null and runRaop's `raopPort ?: port`
 * silently fell back to the AirPlay port (Kodi: :36667 instead of the
 * RAOP service on :36666).
 */
class SpeakerWireTest {

    private fun svc(name: String, host: String, port: Int, raop: Boolean, et: String? = null): Speaker =
        Speaker(name, host, port).apply {
            isRaopService = raop
            this.et = et
        }

    /** The real path: raw NSD entries -> merge -> Intent wire -> engine speaker. */
    private fun realPath(raw: List<Speaker>): Speaker {
        val merged = mergeDeviceSpeakers(raw)
        assertEquals("merge: one device", 1, merged.size)
        return SpeakerWire.decode(SpeakerWire.encode(merged[0]))!!
    }

    /** Exactly CastEngine.runRaop's target expression. */
    private fun failoverTarget(sp: Speaker): Int = sp.raopPort ?: sp.port

    @Test
    fun splitServiceReceiverSurvivesTheWire() {
        // Kodi/LibreELEC through the full real path (AirPlay resolved first).
        val kodi = realPath(
            listOf(
                svc("libreelec", "192.168.123.100", 36667, raop = false),
                svc("libreelec", "192.168.123.100", 36666, raop = true, et = "0,1"),
            ),
        )
        assertEquals("kodi: identity survives", "libreelec", kodi.name)
        assertEquals("kodi: identity survives", "192.168.123.100", kodi.host)
        assertEquals("kodi: AP2 target is the AirPlay port", 36667, kodi.port)
        assertEquals("kodi: raopPort survives the Intent", 36666, kodi.raopPort)
        assertEquals("kodi: raopEt survives the Intent", "0,1", kodi.raopEt)
        assertEquals("kodi: failover target = 36666", 36666, failoverTarget(kodi))
    }

    @Test
    fun raopResolvedFirstSurvivesTheWire() {
        // Same device, RAOP service resolved before AirPlay (order seen in
        // tbart's log — must not matter).
        val kodiRev = realPath(
            listOf(
                svc("libreelec", "192.168.123.100", 36666, raop = true, et = "0,1"),
                svc("libreelec", "192.168.123.100", 36667, raop = false),
            ),
        )
        assertEquals("kodi reversed: raopPort survives", 36666, kodiRev.raopPort)
        assertEquals("kodi reversed: failover target = 36666", 36666, failoverTarget(kodiRev))
    }

    @Test
    fun samePortDeviceIsUnchanged() {
        // HomePod (same port for both services): nothing may change —
        // raopPort stays null and the failover target is the speaker's port.
        val pod = realPath(
            listOf(
                svc("Bedroom", "10.0.0.148", 7000, raop = true, et = "0,3,5"),
                svc("Bedroom", "10.0.0.148", 7000, raop = false),
            ),
        )
        assertEquals("homepod: port 7000", 7000, pod.port)
        assertNull("homepod: raopPort still null", pod.raopPort)
        assertEquals("homepod: et kept", "0,3,5", pod.et)
        assertEquals("homepod: failover target = 7000", 7000, failoverTarget(pod))
    }

    @Test
    fun raopOnlyReceiverSurvivesTheWire() {
        // RAOP-only receiver through the wire.
        val raopOnly = realPath(
            listOf(svc("Express", "10.0.0.50", 5000, raop = true, et = "0,1")),
        )
        assertEquals("raop-only: own port, no raopPort", 5000, raopOnly.port)
        assertNull("raop-only: own port, no raopPort", raopOnly.raopPort)
    }

    @Test
    fun dlnaSpeakerSurvivesTheWire() {
        // DLNA speaker: kind + control endpoints survive unchanged.
        val dlnaSp = Speaker("Sonos", "10.0.0.60", 1400).apply {
            kind = SpeakerKind.DLNA
            dlna = Dlna.DlnaDevice(
                udn = "uuid:RINCON_1",
                name = "Sonos",
                location = "http://10.0.0.60:1400/xml/device_description.xml",
                avTransportUrl = "http://10.0.0.60:1400/MediaRenderer/AVTransport/Control",
                renderingControlUrl = "http://10.0.0.60:1400/MediaRenderer/RenderingControl/Control",
            )
        }
        val dlnaBack = SpeakerWire.decode(SpeakerWire.encode(dlnaSp))!!
        assertEquals("dlna: kind survives", SpeakerKind.DLNA, dlnaBack.kind)
        assertEquals("dlna: device survives", "uuid:RINCON_1", dlnaBack.dlna?.udn)
        assertEquals("dlna: device survives", dlnaSp.dlna!!.avTransportUrl, dlnaBack.dlna?.avTransportUrl)
        assertEquals("dlna: device survives", dlnaSp.dlna!!.renderingControlUrl, dlnaBack.dlna?.renderingControlUrl)
        assertEquals("dlna: device survives", dlnaSp.dlna!!.location, dlnaBack.dlna?.location)
        assertEquals("dlna: session key unchanged", dlnaSp.key, dlnaBack.key)
    }

    @Test
    fun chromecastSpeakerSurvivesTheWire() {
        // Chromecast speaker: route id survives unchanged.
        val castSp = Speaker("TV", "", 0).apply {
            kind = SpeakerKind.CHROMECAST
            castRouteId = "route-123"
        }
        val castBack = SpeakerWire.decode(SpeakerWire.encode(castSp))!!
        assertEquals("chromecast: kind + route survive", SpeakerKind.CHROMECAST, castBack.kind)
        assertEquals("chromecast: kind + route survive", "route-123", castBack.castRouteId)
    }

    @Test
    fun missingHostDecodesToNull() {
        // A wire map with no host decodes to null (service rejects it).
        assertNull("decode: missing host -> null", SpeakerWire.decode(mapOf("port" to 7000)))
    }
}
