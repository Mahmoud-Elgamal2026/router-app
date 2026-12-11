package com.elgamal.wifimanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    @Test fun generatedPasswordsNeverHang() {
        for (len in listOf(8, 10, 12, 14, 16)) {
            repeat(50) {
                val p = com.elgamal.wifimanager.net.PasswordCheck.generate(len)
                assertEquals(len, p.length)
                val st = com.elgamal.wifimanager.net.PasswordCheck.check(p).strength
                assertTrue("$len $st", st == com.elgamal.wifimanager.net.PasswordCheck.Strength.OK || st == com.elgamal.wifimanager.net.PasswordCheck.Strength.STRONG)
            }
        }
    }

    @Test fun subnet() {
        val hosts = Ipv4.hostsInSubnet("192.168.1.37", 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
        assertEquals(1022, Ipv4.hostsInSubnet("10.0.5.9", 16).size)
        assertEquals("9.1.168.192.in-addr.arpa", Ipv4.reverseName("192.168.1.9"))
    }

    @Test fun mac() {
        assertEquals("AA:BB:CC:00:11:22", Mac.normalize("aa-bb-cc-00-11-22"))
        assertTrue(Mac.isRandomized("DA:A1:19:00:00:01"))
        assertEquals(102, Mac.magicPacket("00:11:22:33:44:55")!!.size)
    }

    @Test fun channels() {
        assertEquals(1, WifiMath.channelOf(2412))
        assertEquals(6, WifiMath.channelOf(2437))
        assertEquals(36, WifiMath.channelOf(5180))
        assertEquals(149, WifiMath.channelOf(5745))
    }

    @Test fun dnsRoundTrip() {
        val q = DnsMessage.buildQuery(0x1234, "9.1.168.192.in-addr.arpa", DnsMessage.TYPE_PTR)
        // fake response: copy question, add one PTR answer using a compression pointer to offset 12
        val name = "iPhone-Mahmoud.local".split(".")
        val rdata = java.io.ByteArrayOutputStream()
        for (l in name) { rdata.write(l.length); rdata.write(l.toByteArray()) }
        rdata.write(0)
        val r = rdata.toByteArray()
        val resp = java.io.ByteArrayOutputStream()
        resp.write(q, 0, 6)
        resp.write(0); resp.write(1)
        resp.write(0); resp.write(0); resp.write(0); resp.write(0)
        resp.write(q, 12, q.size - 12)
        resp.write(0xC0); resp.write(12)
        resp.write(0); resp.write(12); resp.write(0); resp.write(1)
        resp.write(0); resp.write(0); resp.write(0); resp.write(60)
        resp.write(0); resp.write(r.size)
        resp.write(r)
        val recs = DnsMessage.parse(resp.toByteArray())
        assertEquals(1, recs.size)
        assertEquals("iPhone-Mahmoud.local", recs[0].data)
        assertEquals("9.1.168.192.in-addr.arpa", recs[0].name)
    }

    @Test fun netbiosQueryShape() {
        val q = NetBios.buildStatusQuery(7)
        assertEquals(50, q.size)
    }

    @Test fun zteXml() {
        val xml = """<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><OBJ_ACCESSDEV_ID><Instance>
            <ParaName>_InstID</ParaName><ParaValue>DEV.HOST1</ParaValue>
            <ParaName>MACAddress</ParaName><ParaValue>aa:bb:cc:dd:ee:ff</ParaValue>
            <ParaName>IPAddress</ParaName><ParaValue>192.168.1.5</ParaValue>
            <ParaName>HostName</ParaName><ParaValue>Galaxy-A54</ParaValue>
            </Instance></OBJ_ACCESSDEV_ID></ajax_response_xml_root>"""
        val objs = Xml.parseZteObjects(xml)
        assertEquals("Galaxy-A54", objs["OBJ_ACCESSDEV_ID"]!![0]["HostName"])
        assertEquals(null, Xml.zteError(xml))
    }

    @Test fun ssdp() {
        val d = Ssdp.parseDescription("<root><device><deviceType>urn:x</deviceType><friendlyName>Living Room TV</friendlyName><manufacturer>Samsung</manufacturer></device></root>")
        assertEquals("Living Room TV", d.friendlyName)
        val s = Ssdp.parseServices("<service><serviceType>urn:dslforum-org:service:Hosts:1</serviceType><controlURL>/upnp/control/hosts</controlURL></service>")
        assertEquals("/upnp/control/hosts", s[0].controlUrl)
    }

    @Test fun oui() {
        val m = OuiParser.parse("Registry,Assignment,Organization Name,Organization Address\nMA-L,F0D5BF,\"Intel Corporate\",\"Lot 8, Jalan\"\n00:1A:11\tGoogle\tGoogle, Inc.")
        assertEquals("Intel Corporate", m["F0D5BF"])
        assertEquals("Google, Inc.", m["001A11"])
    }

    @Test fun channelAnalyzer() {
        val aps = listOf(
            AccessPoint("Neighbour1", "00:00:00:00:00:01", 2437, -45),
            AccessPoint("Neighbour2", "00:00:00:00:00:02", 2437, -50),
            AccessPoint("Home", "00:11:22:33:44:01", 2437, -40),
            AccessPoint("Home", "02:11:22:33:44:05", 5180, -48),
            AccessPoint("Home", "00:99:22:33:44:01", 2412, -70)
        )
        val r = ChannelAnalyzer.analyze(aps, "Home", Band.GHZ_2_4, 6)
        assertTrue(r.best!!.channel == 1 || r.best!!.channel == 11)
        assertTrue(r.shouldChange)
        assertEquals(2, ChannelAnalyzer.estimateAccessPoints(aps, "Home").size)
    }

    @Test fun placement() {
        val rooms = listOf(
            SurveyRoom("1", "Reception", 0, 0, -38.0, hasRouter = true),
            SurveyRoom("2", "Kitchen", 2, 0, -60.0),
            SurveyRoom("3", "Bedroom", 4, 0, -74.0),
            SurveyRoom("4", "Kids", 5, 2, -84.0)
        )
        val r = Placement.analyze(rooms, 6, 4, 3.0)
        assertNotNull(r)
        r!!
        assertTrue(r.model.fitted)
        assertTrue(r.routerSpot!!.x in 1..4)
        assertTrue(r.needsAccessPoint)
        assertNotNull(r.apSpot)
        assertEquals(listOf("Kids"), r.deadRooms.map { it.name })
    }

    @Test fun digest() {
        // RFC 2617 example
        val c = DigestAuth.Challenge("testrealm@host.com", "dcd98b7102dd2f0e8b11d0f600bfb0c093", "auth,auth-int", "5ccc069c403ebaf9f0171e9517f40e41", null)
        val h = DigestAuth.authorization(c, "Mufasa", "Circle Of Life", "GET", "/dir/index.html", 1, "0a4f113b")
        assertTrue(h.contains("response=\"6629fae49393a05397450978507c4ef1\""))
    }

    @Test fun classifier() {
        assertEquals(DeviceType.PHONE, DeviceClassifier.guess("Redmi-Note-15", null, emptySet(), emptySet(), false))
        assertEquals(DeviceType.TV, DeviceClassifier.guess(null, null, setOf("_googlecast._tcp"), emptySet(), false))
    }
}
