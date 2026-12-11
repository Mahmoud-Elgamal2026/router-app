package com.elgamal.wifimanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelParserTest {
    @Test fun zteStickerOneLinePairs() {
        val r = LabelParser.parse(listOf(
            "ZXHN H188A",
            "Wireless Network Name(SSID): WE_E62C40",
            "Wireless Password/PIN: Ab3dK9xQ",
            "Web Login Info: 192.168.1.1",
            "Username: admin Password: Zte@1234"
        ))
        assertEquals("admin", r.username)
        assertEquals("Zte@1234", r.password)
        assertEquals("WE_E62C40", r.ssid)
        assertEquals("Ab3dK9xQ", r.wifiKey)
        assertEquals("192.168.1.1", r.address)
    }

    @Test fun valueOnNextLine() {
        val r = LabelParser.parse(listOf("User Name", "admin", "Password", "q7Wm2pLs", "SSID", "WE_ABC123", "WLAN Key", "k8s7d6f5"))
        assertEquals("admin", r.username)
        assertEquals("q7Wm2pLs", r.password)
        assertEquals("WE_ABC123", r.ssid)
        assertEquals("k8s7d6f5", r.wifiKey)
    }

    @Test fun wirelessPasswordIsNotAdminPassword() {
        val r = LabelParser.parse(listOf("Wireless Password: wifipass1"))
        assertEquals("wifipass1", r.wifiKey)
        assertNull(r.password)
    }

    @Test fun qrWins() {
        val r = LabelParser.parse(listOf("SSID: WE_0CR"), listOf("WIFI:T:WPA;S:WE_E62C40;P:a\\;b;;"))
        assertEquals("WE_E62C40", r.ssid)
        assertEquals("a;b", r.wifiKey)
    }

    @Test fun arabicKeys() {
        val r = LabelParser.parse(listOf("اسم المستخدم: admin", "كلمة المرور: 12345678x"))
        assertEquals("admin", r.username)
        assertEquals("12345678x", r.password)
    }
}
