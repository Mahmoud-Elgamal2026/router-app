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
        assertEquals("user", ZteLogin.alternateUsername("admin"))
        assertEquals("admin", ZteLogin.alternateUsername("user"))
    }
}
