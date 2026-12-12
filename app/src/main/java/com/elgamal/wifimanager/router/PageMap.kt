package com.elgamal.wifimanager.router

import android.content.Context

/**
 * Learns the page names of this router's own web UI while the user browses the router page inside the app:
 * which "view" page each data page is read after. Only page names are kept (never values, cookies or passwords).
 */
object PageMap {
    private const val PREFS = "router_page_map"
    @Volatile private var lastView: String? = null

    private fun prefs(): android.content.SharedPreferences? =
        runCatching { com.elgamal.wifimanager.app.WifiApp.instance.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }.getOrNull()

    private fun param(url: String, name: String): String? =
        Regex("[?&]" + Regex.escape(name) + "=([^&#]*)").find(url)?.groupValues?.get(1)
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            ?.takeIf { Regex("[A-Za-z0-9_.\\-]{1,80}").matches(it) }

    /** Called for every request the router page makes. */
    fun record(url: String?) {
        if (url == null || !url.contains("_type=")) return
        val type = param(url, "_type") ?: return
        val tag = param(url, "_tag") ?: return
        when (type) {
            "menuView" -> lastView = tag
            "menuData" -> {
                if (!tag.endsWith(".lua")) return
                val v = lastView ?: ""
                val p = prefs() ?: return
                if (p.getString(tag, null) != v && (v.isNotEmpty() || !p.contains(tag))) p.edit().putString(tag, v).apply()
            }
        }
    }

    /** Records a page the app found by itself inside a view page of the router (names only). */
    fun put(tag: String, view: String) {
        if (!Regex("[A-Za-z0-9_.\\-]{1,80}").matches(tag) || !Regex("[A-Za-z0-9_]{1,80}").matches(view)) return
        val p = prefs() ?: return
        if (p.getString(tag, null).isNullOrEmpty()) p.edit().putString(tag, view).apply()
    }

    /** The view page the router's own UI opens before reading [tag], if seen. */
    fun viewFor(tag: String): String? = prefs()?.getString(tag, null)?.takeIf { it.isNotEmpty() }

    /** All data pages seen, with their view page. */
    fun all(): List<Pair<String, String>> = prefs()?.all?.mapNotNull { (k, v) -> (v as? String)?.let { it to k } }?.sortedBy { it.second }.orEmpty()

    fun report(): String = all().joinToString("\n") { (v, t) -> "$v -> $t" }.ifEmpty { "(empty)" }
}
