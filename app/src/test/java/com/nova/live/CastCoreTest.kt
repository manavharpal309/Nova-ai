package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastCoreTest {

    private val description = """
        <?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>Living Room TV</friendlyName>
            <modelName>MiTV-4A</modelName>
            <UDN>uuid:11111111-2222-3333-4444-555555555555</UDN>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <controlURL>/upnp/control/AVTransport1</controlURL>
              </service>
              <service>
                <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                <controlURL>http://192.168.1.5:1400/MediaRenderer/RenderingControl/Control</controlURL>
              </service>
              <service>
                <serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
                <controlURL>/upnp/control/ConnectionManager1</controlURL>
              </service>
            </serviceList>
          </device>
        </root>
    """.trimIndent()

    @Test
    fun buildMsearchHasRequiredHeaders() {
        val msg = CastCore.buildMsearch("urn:test:target", 3)
        assertTrue(msg.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(msg.contains("HOST: 239.255.255.250:1900\r\n"))
        assertTrue(msg.contains("MAN: \"ssdp:discover\"\r\n"))
        assertTrue(msg.contains("MX: 3\r\n"))
        assertTrue(msg.contains("ST: urn:test:target\r\n"))
        assertTrue(msg.endsWith("\r\n\r\n"))
        assertTrue(CastCore.buildMsearch("", 99).contains("MX: 5"))
    }

    @Test
    fun parseHeadersAcceptsOnly200Responses() {
        val raw = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.1.5:1400/dd.xml\r\nST: upnp:rootdevice\r\n\r\n"
        val h = CastCore.parseHeaders(raw)
        assertEquals("http://192.168.1.5:1400/dd.xml", h["location"])
        assertEquals("upnp:rootdevice", h["st"])
        assertTrue(CastCore.parseHeaders("HTTP/1.1 404 Not Found\r\nLOCATION: http://192.168.1.5/dd.xml\r\n").isEmpty())
        assertTrue(CastCore.parseHeaders("").isEmpty())
    }

    @Test
    fun locationMustBeHttpOnLocalNetwork() {
        val local = "HTTP/1.1 200 OK\r\nLocation: http://192.168.1.5:1400/dd.xml\r\n\r\n"
        assertEquals("http://192.168.1.5:1400/dd.xml", CastCore.locationFrom(local))
        val ten = "HTTP/1.1 200 OK\r\nLOCATION: http://10.0.0.9:80/desc.xml\r\n\r\n"
        assertEquals("http://10.0.0.9:80/desc.xml", CastCore.locationFrom(ten))
        val pub = "HTTP/1.1 200 OK\r\nLOCATION: http://8.8.8.8/desc.xml\r\n\r\n"
        assertNull(CastCore.locationFrom(pub))
        val https = "HTTP/1.1 200 OK\r\nLOCATION: https://192.168.1.5/desc.xml\r\n\r\n"
        assertNull(CastCore.locationFrom(https))
        val missing = "HTTP/1.1 200 OK\r\nST: upnp:rootdevice\r\n\r\n"
        assertNull(CastCore.locationFrom(missing))
    }

    @Test
    fun localHostRules() {
        assertTrue(CastCore.isLocalHost("192.168.0.10"))
        assertTrue(CastCore.isLocalHost("10.1.2.3"))
        assertTrue(CastCore.isLocalHost("172.20.0.1"))
        assertTrue(CastCore.isLocalHost("127.0.0.1"))
        assertTrue(CastCore.isLocalHost("169.254.1.1"))
        assertTrue(CastCore.isLocalHost("localhost"))
        assertTrue(CastCore.isLocalHost("tv.local"))
        assertTrue(CastCore.isLocalHost("mytv"))
        assertFalse(CastCore.isLocalHost("8.8.8.8"))
        assertFalse(CastCore.isLocalHost("172.32.0.1"))
        assertFalse(CastCore.isLocalHost("example.com"))
        assertFalse(CastCore.isLocalHost(""))
    }

    @Test
    fun hostOfAndResolveUrl() {
        assertEquals("192.168.1.5", CastCore.hostOf("http://192.168.1.5:1400/dd.xml"))
        assertEquals("", CastCore.hostOf("not a url"))
        assertEquals("http://192.168.1.5:1400/upnp/control/AVTransport1", CastCore.resolveUrl("http://192.168.1.5:1400/dd.xml", "/upnp/control/AVTransport1"))
        assertEquals("http://192.168.1.5:1400/x/ctrl", CastCore.resolveUrl("http://192.168.1.5:1400/dd.xml", "x/ctrl"))
        assertEquals("http://10.0.0.2:80/rcs", CastCore.resolveUrl("http://192.168.1.5:1400/dd.xml", "http://10.0.0.2:80/rcs"))
        assertEquals("", CastCore.resolveUrl("http://192.168.1.5:1400/dd.xml", "  "))
        assertEquals("", CastCore.resolveUrl("bad url", "/x"))
    }

    @Test
    fun parseDescriptionExtractsDeviceAndServices() {
        val d = CastCore.parseDescription(description, "http://192.168.1.5:1400/dd.xml")
        assertNotNull(d)
        d!!
        assertEquals("11111111-2222-3333-4444-555555555555", d.id)
        assertEquals("Living Room TV", d.name)
        assertEquals("MiTV-4A", d.model)
        assertEquals("192.168.1.5", d.host)
        assertTrue(d.hasAvTransport)
        assertTrue(d.hasRenderingControl)
        assertEquals("http://192.168.1.5:1400/upnp/control/AVTransport1", d.avTransportUrl)
        assertEquals("http://192.168.1.5:1400/MediaRenderer/RenderingControl/Control", d.renderingControlUrl)
    }

    @Test
    fun parseDescriptionRejectsJunkAndHandlesMissingParts() {
        assertNull(CastCore.parseDescription("", "http://192.168.1.5/dd.xml"))
        assertNull(CastCore.parseDescription("<root><device></device></root>", "http://192.168.1.5/dd.xml"))
        val minimal = "<root><device><friendlyName>Speaker &amp; Co</friendlyName></device></root>"
        val d = CastCore.parseDescription(minimal, "http://192.168.1.9:8080/d.xml")
        assertNotNull(d)
        assertEquals("Speaker & Co", d!!.name)
        assertEquals("192.168.1.9", d.id)
        assertFalse(d.hasAvTransport)
        assertFalse(d.hasRenderingControl)
        val noControl = "<root><device><friendlyName>X</friendlyName><UDN>uuid:abc</UDN><serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType></service></serviceList></device></root>"
        val d2 = CastCore.parseDescription(noControl, "http://192.168.1.5:1400/dd.xml")
        assertEquals("abc", d2!!.id)
        assertFalse(d2.hasAvTransport)
    }

    @Test
    fun mergeDeviceKeepsOldControlUrlsWhenFreshMissing() {
        val old = CastCore.Device("abc", "Old TV", "M1", "http://192.168.1.5:1400/dd.xml", "http://192.168.1.5/avt", "http://192.168.1.5/rcs")
        val fresh = CastCore.Device("abc", "New TV", "", "http://192.168.1.5:1400/dd2.xml", "", "")
        val merged = CastCore.mergeDevice(old, fresh)
        assertEquals("New TV", merged.name)
        assertEquals("M1", merged.model)
        assertEquals("http://192.168.1.5/avt", merged.avTransportUrl)
        assertEquals("http://192.168.1.5/rcs", merged.renderingControlUrl)
        assertEquals("http://192.168.1.5:1400/dd2.xml", merged.location)
        assertEquals(fresh, CastCore.mergeDevice(null, fresh))
    }

    @Test
    fun soapEnvelopeEscapesArgsAndParsesValues() {
        val env = CastCore.soapEnvelope(
            CastCore.AVT_SERVICE, "SetAVTransportURI",
            listOf("InstanceID" to "0", "CurrentURI" to "http://192.168.1.5/a.mp4?x=1&y=2", "CurrentURIMetaData" to "<tag attr=\"v\">")
        )
        assertTrue(env.contains("<CurrentURI>http://192.168.1.5/a.mp4?x=1&amp;y=2</CurrentURI>"))
        assertTrue(env.contains("&lt;tag attr=&quot;v&quot;&gt;"))
        assertTrue(env.contains("xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\""))
        assertTrue(env.contains("<s:Body><u:SetAVTransportURI"))

        val values = CastCore.parseSoap(
            "<s:Envelope><s:Body><u:GetTransportInfoResponse><CurrentTransportState>PLAYING</CurrentTransportState><CurrentSpeed>1</CurrentSpeed></u:GetTransportInfoResponse></s:Body></s:Envelope>"
        )
        assertEquals("PLAYING", values["CurrentTransportState"])
        assertEquals("1", values["CurrentSpeed"])
        assertEquals("A & B", CastCore.parseSoap("<x><v>A &amp; B</v></x>")["v"])
    }

    @Test
    fun parseSoapResponseDetectsFaults() {
        val success = CastCore.parseSoapResponse(200, "<Envelope><Body><Response><CurrentVolume>42</CurrentVolume></Response></Body></Envelope>")
        assertTrue(success.ok)
        assertEquals("42", success.values["CurrentVolume"])
        assertTrue(success.error.code.isEmpty())

        val fault = CastCore.parseSoapResponse(
            500,
            "<s:Envelope><s:Body><s:Fault><faultcode>s:Client</faultcode><detail><UPnPError><errorCode>701</errorCode><errorDescription>Transition not available</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"
        )
        assertFalse(fault.ok)
        assertEquals("701", fault.error.code)
        assertEquals("Transition not available", fault.error.description)

        val httpErr = CastCore.parseSoapResponse(404, "")
        assertFalse(httpErr.ok)
    }

    @Test
    fun smallHelpers() {
        assertEquals(0, CastCore.clampVolume(-5))
        assertEquals(50, CastCore.clampVolume(50))
        assertEquals(100, CastCore.clampVolume(150))
        assertEquals(1, CastCore.parseOnOff("ON"))
        assertEquals(1, CastCore.parseOnOff("haan"))
        assertEquals(0, CastCore.parseOnOff("off"))
        assertEquals(0, CastCore.parseOnOff("0"))
        assertNull(CastCore.parseOnOff("maybe"))
        assertEquals("playing", CastCore.transportStateLabel("PLAYING"))
        assertEquals("paused", CastCore.transportStateLabel("PAUSED_PLAYBACK"))
        assertEquals("stopped", CastCore.transportStateLabel("STOPPED"))
        assertEquals("loading", CastCore.transportStateLabel("TRANSITIONING"))
        assertEquals("no media", CastCore.transportStateLabel("NO_MEDIA_PRESENT"))
        assertEquals("custom", CastCore.transportStateLabel("CUSTOM"))
        assertEquals("unknown", CastCore.transportStateLabel(""))
        assertTrue(CastCore.isValidMediaUrl("http://192.168.1.5/a.mp4"))
        assertTrue(CastCore.isValidMediaUrl("https://example.com/v.mp4"))
        assertFalse(CastCore.isValidMediaUrl("ftp://example.com/v.mp4"))
        assertFalse(CastCore.isValidMediaUrl("http://"))
        assertEquals("abc", CastCore.normalizeDeviceId("uuid:ABC", "http://192.168.1.5/d.xml"))
        assertEquals("192.168.1.5", CastCore.normalizeDeviceId("", "http://192.168.1.5/d.xml"))
        val line = CastCore.deviceLine(2, CastCore.Device("abc", "TV", "Mi", "http://192.168.1.5/d.xml", "http://x/avt", ""))
        assertTrue(line.startsWith("2. TV (Mi) · 192.168.1.5 · play/control"))
        assertTrue(line.endsWith("id abc"))
    }
}
