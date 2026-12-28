package com.opus.airvia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for the per-device merge of NSD AirPlay/RAOP services
 * (Airvia 1.2.4, issue #2): split-service receivers like Kodi/LibreELEC
 * advertise _airplay._tcp and _raop._tcp on DIFFERENT ports, and the
 * RAOP failover must target the RAOP port, not the AirPlay port.
 */
class DiscoveryMergeTest {

    private fun svc(name: String, host: String, port: Int, raop: Boolean, et: String? = null): Speaker =
        Speaker(name, host, port).apply {
            isRaopService = raop
            this.et = et
        }

    @Test
    fun splitServiceReceiverKeepsRaopPort() {
        // Kodi/LibreELEC: one device, AirPlay :36667 (no et), RAOP :36666 (et 0,1).
        val kodi = mergeDeviceSpeakers(
            listOf(
                svc("libreelec", "192.168.123.100", 36667, raop = false),
                svc("libreelec", "192.168.123.100", 36666, raop = true, et = "0,1"),
            ),
        )
        assertEquals("kodi: merged to one device", 1, kodi.size)
        assertEquals("kodi: primary port is the AirPlay port", 36667, kodi[0].port)
        assertEquals("kodi: raopPort remembered", 36666, kodi[0].raopPort)
        assertEquals("kodi: raopEt remembered", "0,1", kodi[0].raopEt)
        assertEquals("kodi: failover target = raopPort", 36666, (kodi[0].raopPort ?: kodi[0].port))
    }

    @Test
    fun resolveOrderDoesNotMatter() {
        // Same pair, RAOP resolved first (resolve order must not matter).
        val kodiRev = mergeDeviceSpeakers(
            listOf(
                svc("libreelec", "192.168.123.100", 36666, raop = true, et = "0,1"),
                svc("libreelec", "192.168.123.100", 36667, raop = false),
            ),
        )
        assertEquals("kodi reversed: still one device, AirPlay primary", 1, kodiRev.size)
        assertEquals("kodi reversed: still one device, AirPlay primary", 36667, kodiRev[0].port)
        assertEquals("kodi reversed: still one device, AirPlay primary", 36666, kodiRev[0].raopPort)
    }

    @Test
    fun samePortServicesMerge() {
        // HomePod: both services on :7000 — merged, no separate RAOP port.
        val pod = mergeDeviceSpeakers(
            listOf(
                svc("Bedroom", "10.0.0.148", 7000, raop = true, et = "0,3,5"),
                svc("Bedroom", "10.0.0.148", 7000, raop = false),
            ),
        )
        assertEquals("homepod: merged to one device", 1, pod.size)
        assertNull("homepod: raopPort null (same port)", pod[0].raopPort)
        assertEquals("homepod: et kept from RAOP TXT", "0,3,5", pod[0].et)
        assertEquals("homepod: failover target = own port", 7000, (pod[0].raopPort ?: pod[0].port))
    }

    @Test
    fun raopOnlyReceiverPassesThrough() {
        // RAOP-only receiver (old AirPort Express style): passes through.
        val raopOnly = mergeDeviceSpeakers(
            listOf(svc("Express", "10.0.0.50", 5000, raop = true, et = "0,1")),
        )
        assertEquals("raop-only: single entry, own port", 1, raopOnly.size)
        assertEquals("raop-only: single entry, own port", 5000, raopOnly[0].port)
        assertNull("raop-only: single entry, own port", raopOnly[0].raopPort)
    }

    @Test
    fun airPlayOnlyDevicePassesThrough() {
        // AirPlay-only device: passes through.
        val apOnly = mergeDeviceSpeakers(
            listOf(svc("TV", "10.0.0.60", 7000, raop = false)),
        )
        assertEquals("airplay-only: single entry", 1, apOnly.size)
        assertNull("airplay-only: single entry", apOnly[0].raopPort)
    }

    @Test
    fun sameNameOnTwoHostsStaysSeparate() {
        // Same display name on two different hosts must NOT merge.
        val twoHosts = mergeDeviceSpeakers(
            listOf(
                svc("Speaker", "10.0.0.1", 7000, raop = false),
                svc("Speaker", "10.0.0.2", 7000, raop = false),
            ),
        )
        assertEquals("same name, two hosts: two devices", 2, twoHosts.size)
    }

    @Test
    fun firstSeenOrderIsPreserved() {
        // First-seen device order is preserved across devices.
        val multi = mergeDeviceSpeakers(
            listOf(
                svc("libreelec", "192.168.123.100", 36667, raop = false),
                svc("Bedroom", "10.0.0.148", 7000, raop = false),
                svc("libreelec", "192.168.123.100", 36666, raop = true, et = "0,1"),
            ),
        )
        assertEquals("order: kodi first, homepod second", 2, multi.size)
        assertEquals("order: kodi first, homepod second", "libreelec", multi[0].name)
        assertEquals("order: kodi first, homepod second", "Bedroom", multi[1].name)
    }
}
