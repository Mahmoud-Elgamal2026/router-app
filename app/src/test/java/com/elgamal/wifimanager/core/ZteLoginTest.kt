package com.elgamal.wifimanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZteLoginTest {
    @Test fun successWithSpacesIsNotWrongPassword() {
        // The old check treated `"loginErrMsg": ""` (with a space) as a wrong password.
        val r = ZteLogin.parseReply("""{"lockingTime": 0, "loginErrMsg": "", "promptMsg": "", "sess_token": "abc123"}""")
        assertEquals(ZteLogin.Reply.Ok("abc123", false), r)
    }

    @Test fun refreshMeansSuccess() {
        val r = ZteLogin.parseReply("""{"login_need_refresh":true,"lockingTime":0,"loginErrMsg":"","promptMsg":"","sess_token":"t9"}""")
        assertEquals(ZteLogin.Reply.Ok("t9", true), r)
    }

    @Test fun wrongPasswordKeepsRouterMessage() {
        val r = ZteLogin.parseReply("""{"lockingTime":0,"loginErrMsg":"Username or password error","sess_token":"x"}""")
        assertEquals(ZteLogin.Reply.Wrong("Username or password error"), r)
    }

    @Test fun lockedAndOtherUser() {
        assertEquals(ZteLogin.Reply.Locked(60), ZteLogin.parseReply("""{"lockingTime":"60","loginErrMsg":"locked"}"""))
        assertEquals(ZteLogin.Reply.OtherUser, ZteLogin.parseReply("""{"loginErrMsg":"e_exceed_max_user_preempt"}"""))
        assertEquals(ZteLogin.Reply.Unknown, ZteLogin.parseReply("<html>hello</html>"))
    }

    @Test fun entryAndEncryptedFlag() {
        val e = ZteLogin.parseEntry("""{"lockingTime":0,"loginErrMsg":"","promptMsg":"","sess_token":"s1"}""")!!
        assertEquals("s1", e.sessToken); assertEquals(0, e.lockSeconds); assertFalse(e.encrypted)
        assertTrue(ZteLogin.parseEntry("""{"sess_token":"s1","pubkey":"MIIB"}""")!!.encrypted)
        assertNull(ZteLogin.parseEntry("<html></html>"))
    }

    @Test fun sessionChecks() {
        val data = "<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><OBJ_X><Instance></Instance></OBJ_X></ajax_response_xml_root>"
        assertTrue(ZteLogin.isDataReply(data))
        assertFalse(ZteLogin.isDataReply("<ajax_response_xml_root><IF_ERRORSTR>SessionTimeout</IF_ERRORSTR></ajax_response_xml_root>"))
        // A signed-in page that only mentions login_entry in its scripts is still signed in.
        assertTrue(ZteLogin.isSignedInPage(200, "<div id='statusMgr'></div><script>var u='?_type=loginData&_tag=login_entry';</script>"))
        assertFalse(ZteLogin.isSignedInPage(200, "<html><input id=\"Frm_Username\"><input type=\"password\"></html>"))
    }

    @Test fun hexEscapedSessionToken() {
        assertEquals("12ab", ZteLogin.sessionToken("""var _sessionTmpToken = "\x31\x32\x61\x62";"""))
        assertEquals("zz", ZteLogin.sessionToken("<_sessionTOKEN>zz</_sessionTOKEN>"))
        // a page can set the token twice; the browser ends up with the last one
        assertEquals("ab", ZteLogin.sessionToken("""var _sessionTmpToken = "\x31"; var _sessionTmpToken = "\x61\x62";"""))
        assertEquals("user", ZteLogin.alternateUsername("admin"))
        assertEquals("admin", ZteLogin.alternateUsername("user"))
    }
}

class SpeedVerdictTest {
    @Test fun grades() {
        assertEquals(SpeedGrade.EXCELLENT, SpeedVerdict.download(80.0))
        assertEquals(SpeedGrade.GOOD, SpeedVerdict.download(20.0))
        assertEquals(SpeedGrade.WEAK, SpeedVerdict.download(4.0))
        assertEquals(SpeedGrade.GOOD, SpeedVerdict.upload(8.0))
        assertEquals(SpeedGrade.EXCELLENT, SpeedVerdict.ping(12.0))
        assertEquals(SpeedGrade.WEAK, SpeedVerdict.ping(150.0))
    }

    @Test fun gaugePosition() {
        assertEquals(0.0, SpeedVerdict.position(0.0), 1e-9)
        assertEquals(0.5, SpeedVerdict.position(50.0), 1e-9)
        assertEquals(1.0, SpeedVerdict.position(5000.0), 1e-9)
        assertTrue(SpeedVerdict.position(30.0) in 0.375..0.5)
    }
}

class RouterTunerTest {
    private fun page(view: String, objs: Map<String, List<Map<String, String>>>) = com.elgamal.wifimanager.router.TunePage(view, "$view.lua", objs)

    @org.junit.Test fun suggestsSaferAndClearerSettings() {
        val pages = listOf(
            page("wlanAdvanced", mapOf("OBJ_WLANSETTING_ID" to listOf(
                mapOf("_InstID" to "DEV.WIFI.RD1", "Band" to "2.4GHz", "Channel" to "6", "BandWidth" to "20/40MHz", "TxPower" to "60"),
                mapOf("_InstID" to "DEV.WIFI.RD2", "Band" to "5GHz", "Channel" to "0", "BandWidth" to "80MHz", "TxPower" to "100")))),
            page("wlanBasic", mapOf("OBJ_WLANAP_ID" to listOf(
                mapOf("_InstID" to "DEV.WIFI.AP1", "ESSID" to "Home", "Enable" to "1", "BeaconType" to "WPAand11i", "WPAEncryptionModes" to "TKIPandAESEncryption", "KeyPassphrase" to "secret123"),
                mapOf("_InstID" to "DEV.WIFI.AP2", "ESSID" to "Old", "Enable" to "0", "BeaconType" to "Basic")))),
            page("wlanWPS", mapOf("OBJ_WPS_ID" to listOf(mapOf("_InstID" to "W1", "Enable" to "1"))))
        )
        val scan = listOf(
            AccessPoint("n1", "aa:00:00:00:00:01", 2437, -45), AccessPoint("n2", "aa:00:00:00:00:02", 2437, -50),
            AccessPoint("n3", "aa:00:00:00:00:03", 2437, -55), AccessPoint("Home", "bb:00:00:00:00:01", 2437, -40)
        )
        val items = com.elgamal.wifimanager.router.RouterTuner.suggest(pages, "ZXHN H188A", "V1", "8.8.8.8", scan, "Home", false)
        fun item(k: com.elgamal.wifimanager.router.TuneKey) = items.first { it.key == k }
        val K = com.elgamal.wifimanager.router.TuneKey.CHANNEL_24
        org.junit.Assert.assertEquals("6", item(K).current)
        org.junit.Assert.assertTrue(item(K).suggested == "1" || item(K).suggested == "11")
        org.junit.Assert.assertEquals("20MHz", item(com.elgamal.wifimanager.router.TuneKey.WIDTH_24).suggested)
        org.junit.Assert.assertEquals("100", item(com.elgamal.wifimanager.router.TuneKey.TX_POWER_24).suggested)
        org.junit.Assert.assertNull(item(com.elgamal.wifimanager.router.TuneKey.TX_POWER_5).suggested)
        org.junit.Assert.assertEquals("11i", item(com.elgamal.wifimanager.router.TuneKey.SECURITY).suggested)
        org.junit.Assert.assertEquals("AESEncryption", item(com.elgamal.wifimanager.router.TuneKey.ENCRYPTION).suggested)
        org.junit.Assert.assertEquals("0", item(com.elgamal.wifimanager.router.TuneKey.WPS).suggested)
        org.junit.Assert.assertEquals(com.elgamal.wifimanager.router.TuneStatus.UNSUPPORTED, item(com.elgamal.wifimanager.router.TuneKey.UPNP).status)
        // the switched-off network is skipped, and no password ever shows up as a field
        org.junit.Assert.assertEquals(1, items.count { it.key == com.elgamal.wifimanager.router.TuneKey.SECURITY })
        org.junit.Assert.assertTrue(com.elgamal.wifimanager.router.RouterTuner.fields(pages).none { it.name.contains("Pass") })
    }

    @org.junit.Test fun fiveGhzStaysOnChannelsEveryCountryAllows() {
        val R = com.elgamal.wifimanager.router.RouterTuner
        val radio = mapOf("_InstID" to "DEV.WIFI.RD2", "Band" to "5GHz", "Channel" to "36", "BandWidth" to "80MHz")
        org.junit.Assert.assertEquals(listOf(36, 40, 44, 48), R.allowedChannels(radio, com.elgamal.wifimanager.core.Band.GHZ_5))
        org.junit.Assert.assertEquals(listOf(36, 40, 149), R.allowedChannels(radio + ("PossibleChannels" to "36,40,52,149"), com.elgamal.wifimanager.core.Band.GHZ_5))
        // busy 36, empty 149 nearby: 149 is never suggested when the router doesn't list it
        val scan = (1..4).map { AccessPoint("n$it", "aa:00:00:00:00:0$it", 5180, -45) } + AccessPoint("Home", "bb:00:00:00:00:01", 5180, -40)
        val items = R.suggest(listOf(page("wlanAdvanced", mapOf("OBJ_WLANSETTING_ID" to listOf(radio)))), null, null, null, scan, "Home", null)
        val ch = items.first { it.key == com.elgamal.wifimanager.router.TuneKey.CHANNEL_5 }
        org.junit.Assert.assertTrue(ch.suggested == null || ch.suggested!!.toInt() in 36..48)
        org.junit.Assert.assertTrue(ch.allowed!!.none { it == "149" })
    }
}
