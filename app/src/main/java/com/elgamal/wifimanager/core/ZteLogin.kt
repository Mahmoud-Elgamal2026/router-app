package com.elgamal.wifimanager.core

/**
 * Pure parsing for the ZTE "Lua" web UI login (H188A and relatives), kept apart from the network code so it
 * can be unit tested. Nothing here guesses or bypasses a password: it only reads what the router answered.
 */
object ZteLogin {

    /** What the router said about the login page before we send anything. */
    data class Entry(val sessToken: String?, val lockSeconds: Int?, val encrypted: Boolean)

    sealed class Reply {
        /** Router accepted the login (empty error message, or it asked the page to refresh). */
        data class Ok(val sessToken: String?, val needRefresh: Boolean) : Reply()
        data class Wrong(val message: String) : Reply()
        data class Locked(val seconds: Int) : Reply()
        object OtherUser : Reply()
        /** The body is not the JSON we know; the caller must confirm the session another way. */
        object Unknown : Reply()
    }

    private fun str(body: String, key: String): String? =
        Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(body)?.groupValues?.get(1)

    private fun hasKey(body: String, key: String): Boolean =
        Regex("\"" + Regex.escape(key) + "\"\\s*:").containsMatchIn(body)

    fun lockSeconds(body: String): Int? =
        Regex("\"lockingTime\"\\s*:\\s*\"?(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()

    fun parseEntry(body: String): Entry? {
        if (!hasKey(body, "sess_token") && !hasKey(body, "lockingTime") && !hasKey(body, "loginErrMsg")) return null
        val encrypted = listOf("pubkey", "publicKey", "public_key", "encryptType", "asyEncrypt", "rsa_n").any { hasKey(body, it) }
        return Entry(str(body, "sess_token")?.ifBlank { null }, lockSeconds(body), encrypted)
    }

    fun parseReply(body: String): Reply {
        val b = body.trim()
        if (b.contains("e_exceed_max_user_preempt", true) || Regex("\"[a-z_]*preempt[a-z_]*\"", RegexOption.IGNORE_CASE).containsMatchIn(b)) return Reply.OtherUser
        val lock = lockSeconds(b)
        val err = str(b, "loginErrMsg")
        val known = hasKey(b, "loginErrMsg") || hasKey(b, "sess_token") || hasKey(b, "login_need_refresh") || hasKey(b, "lockingTime")
        if (!known) return Reply.Unknown
        if (lock != null && lock > 0) return Reply.Locked(lock)
        val refresh = Regex("\"login_need_refresh\"\\s*:\\s*\"?(true|1)", RegexOption.IGNORE_CASE).containsMatchIn(b)
        if (!err.isNullOrBlank() && !refresh) return Reply.Wrong(err)
        // A null error ("loginErrMsg":null) counts as no error.
        return Reply.Ok(str(b, "sess_token")?.ifBlank { null }, refresh)
    }

    /** The router answered with its login page instead of the page we asked for. */
    fun looksLikeLoginPage(body: String): Boolean {
        if (body.contains("Frm_Username") || body.contains("Frm_Password") || body.contains("id=\"Frm_Logintoken\"")) return true
        if (body.contains("<html", true) && body.contains("login_entry") &&
            (body.contains("type=\"password\"", true) || body.contains("type='password'", true))) return true
        return false
    }

    fun sessionTimedOut(body: String): Boolean =
        body.contains("SessionTimeout", true) || Xml.zteError(body)?.contains("Timeout", true) == true

    /** A menuData reply that is real data, not an error and not the login page. */
    fun isDataReply(body: String): Boolean =
        body.contains("<ajax_response_xml_root", true) && !sessionTimedOut(body) && !looksLikeLoginPage(body)

    /** A menuView page that is a real settings page (signed in). */
    fun isSignedInPage(code: Int, body: String): Boolean =
        code in 200..299 && body.isNotBlank() && !sessionTimedOut(body) && !looksLikeLoginPage(body)

    /**
     * The token the Lua UI needs for writes. Pages carry it as `_sessionTmpToken = "\x31\x32..."`
     * (hex escaped) or as a plain `<_sessionTOKEN>` XML tag.
     */
    fun sessionToken(body: String): String? {
        Regex("<_sessionTOKEN>([^<]+)</_sessionTOKEN>").find(body)?.groupValues?.get(1)?.let { return it }
        // a page can set it more than once; the last one is the one the router expects
        val raw = Regex("_sessionTmpToken\\s*=\\s*\"([^\"]*)\"").findAll(body).lastOrNull()?.groupValues?.get(1) ?: return null
        val out = StringBuilder()
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '\\' && i + 3 < raw.length && raw[i + 1] == 'x') {
                val v = raw.substring(i + 2, i + 4).toIntOrNull(16)
                if (v != null) { out.append(v.toChar()); i += 4; continue }
            }
            out.append(raw[i]); i++
        }
        return out.toString().ifBlank { null }
    }

    /** The other usual username on WE / ZTE stickers, for the user's "try another way" tap. */
    fun alternateUsername(current: String): String = if (current.trim().equals("admin", true)) "user" else "admin"
}
