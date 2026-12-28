package com.opus.airvia.dlna

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SSDP, device description and SOAP handling. */
class DlnaTest {

    @Test
    fun ssdpLocationIsParsed() {
        val resp = "HTTP/1.1 200 OK\r\n" +
            "LOCATION: http://10.0.0.50:1400/xml/device_description.xml\r\n" +
            "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n"
        assertEquals(
            "dlna ssdp location",
            "http://10.0.0.50:1400/xml/device_description.xml",
            Dlna.parseSsdpLocation(resp),
        )
        assertNull("dlna ssdp no location", Dlna.parseSsdpLocation("HTTP/1.1 200 OK\r\n\r\n"))
    }

    @Test
    fun mSearchRequestShape() {
        val search = Dlna.buildMSearch(Dlna.MEDIA_RENDERER_ST).toString(Charsets.UTF_8)
        assertTrue("dlna m-search shape", search.startsWith("M-SEARCH * HTTP/1.1"))
        assertTrue("dlna m-search shape", search.contains("ST: urn:schemas-upnp-org:device:MediaRenderer:1"))
    }

    @Test
    fun deviceDescriptionIsParsed() {
        val xml = """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <device>
    <friendlyName>Living Room</friendlyName>
    <UDN>uuid:RINCON_123</UDN>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <controlURL>/MediaRenderer/AVTransport/Control</controlURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
        <controlURL>/MediaRenderer/RenderingControl/Control</controlURL>
      </service>
    </serviceList>
  </device>
</root>"""
        val desc = Dlna.parseDeviceDesc(xml, "http://10.0.0.50:1400/xml/device_description.xml")
        assertNotNull("dlna desc parsed", desc)
        assertEquals("dlna desc name", "Living Room", desc?.name)
        assertEquals(
            "dlna desc av url",
            "http://10.0.0.50:1400/MediaRenderer/AVTransport/Control",
            desc?.avTransportUrl,
        )
        assertEquals(
            "dlna desc rc url",
            "http://10.0.0.50:1400/MediaRenderer/RenderingControl/Control",
            desc?.renderingControlUrl,
        )
    }

    @Test
    fun descriptionWithoutAvTransportIsRejected() {
        val noAv = """<root><device><friendlyName>X</friendlyName><UDN>uuid:1</UDN></device></root>"""
        assertNull("dlna desc without AVTransport", Dlna.parseDeviceDesc(noAv, "http://h/d.xml"))
    }

    @Test
    fun soapEnvelopeNamesTheAction() {
        val env = Dlna.buildSoapEnvelope(
            "urn:schemas-upnp-org:service:AVTransport:1", "Play", "<InstanceID>0</InstanceID>")
        assertTrue("dlna soap envelope", env.contains("<u:Play xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"))
    }

    @Test
    fun didlEscapesMarkup() {
        val didl = Dlna.didlLite("http://10.0.0.2:8899/stream.wav?a=1&b=2", "Tom & Jerry")
        assertTrue("dlna didl escapes", didl.contains("a=1&amp;b=2"))
        assertTrue("dlna didl escapes", didl.contains("Tom &amp; Jerry"))
        assertTrue("dlna didl escapes", didl.contains("audio/x-wav"))
    }
}
