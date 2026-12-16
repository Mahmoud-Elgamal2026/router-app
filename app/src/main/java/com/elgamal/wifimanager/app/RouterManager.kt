package com.elgamal.wifimanager.app

import android.content.Context
import com.elgamal.wifimanager.data.GuestSession
import com.elgamal.wifimanager.data.RouterProfile
import com.elgamal.wifimanager.data.SecretBox
import com.elgamal.wifimanager.data.Store
import com.elgamal.wifimanager.data.WifiSnapshot
import com.elgamal.wifimanager.net.LinkSnapshot
import com.elgamal.wifimanager.net.PasswordCheck
import com.elgamal.wifimanager.router.Capability
import com.elgamal.wifimanager.router.FailReason
import com.elgamal.wifimanager.router.RouterAdapter
import com.elgamal.wifimanager.router.RouterDetector
import com.elgamal.wifimanager.router.RouterException
import com.elgamal.wifimanager.router.RouterKind
import com.elgamal.wifimanager.router.WifiConfig
import com.elgamal.wifimanager.router.ZteH188aAdapter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Keeps the saved routers (home, work...) and one live session for the active one. */
class RouterManager(private val context: Context, private val store: Store) {
    private val mutex = Mutex()
    private var adapter: RouterAdapter? = null
    private var adapterFor: String? = null

    val profiles get() = store.routers.value

    fun active(): RouterProfile? {
        val id = store.settings.value.activeRouterId
        return profiles.firstOrNull { it.id == id } ?: profiles.firstOrNull()
    }

    fun setActive(id: String) {
        store.updateSettings { it.copy(activeRouterId = id) }
    }

    /** Switch to the saved router that matches the current network, if any. */
    fun autoSelect(link: LinkSnapshot): RouterProfile? {
        val match = profiles.firstOrNull { p -> (p.ssidHint != null && p.ssidHint == link.ssid) }
            ?: profiles.firstOrNull { p -> p.gatewayHint != null && p.gatewayHint == link.gateway }
        if (match != null && match.id != store.settings.value.activeRouterId) setActive(match.id)
        return match ?: active()
    }

    fun saveProfile(label: String, kind: RouterKind, host: String, username: String, password: String?, remember: Boolean, link: LinkSnapshot, existingId: String? = null): RouterProfile {
        val id = existingId ?: UUID.randomUUID().toString()
        val p = RouterProfile(
            id = id, label = label.ifBlank { "Router" }, adapterId = kind.name, host = host, username = username,
            encPassword = if (remember && !password.isNullOrEmpty()) SecretBox.encrypt(password) else null,
            ssidHint = link.ssid, gatewayHint = link.gateway
        )
        store.updateRouters { list -> list.filterNot { it.id == id } + p }
        setActive(id)
        return p
    }

    fun deleteProfile(id: String) {
        store.updateRouters { l -> l.filterNot { it.id == id } }
        store.removeSnapshots(id)
        if (adapterFor == id) { adapter = null; adapterFor = null }
    }

    fun savedPassword(p: RouterProfile): String? = SecretBox.decrypt(p.encPassword)

    fun current(): RouterAdapter? = adapter?.takeIf { adapterFor == active()?.id }

    fun adapterFor(p: RouterProfile): RouterAdapter {
        val existing = adapter
        if (existing != null && adapterFor == p.id) return existing
        val kind = try { RouterKind.valueOf(p.adapterId) } catch (e: Exception) { RouterKind.GENERIC }
        val a = RouterDetector.create(kind, p.host, store.settings.value.experimentalWrites)
        adapter = a; adapterFor = p.id
        return a
    }

    /** Recreate the adapter, e.g. after the experimental-writes switch changed. */
    fun reset() { adapter = null; adapterFor = null }

    private val sessionPrefs = context.getSharedPreferences("router_session", Context.MODE_PRIVATE)

    /** True after the user taps «خروج» (kept after the app closes); until then the app keeps itself signed in. */
    @Volatile var signedOut = sessionPrefs.getBoolean("signed_out", false)
        private set
    private fun setSignedOut(v: Boolean) {
        signedOut = v
        runCatching { sessionPrefs.edit().putBoolean("signed_out", v).apply() }
    }
    fun markSignedOut() = setSignedOut(true)

    /** When the last quiet sign-in through the router page failed, so a router that isn't answering isn't asked every minute. */
    @Volatile private var quietFailedAt = 0L

    suspend fun login(p: RouterProfile, password: String?): RouterAdapter = mutex.withLock {
        val a = adapterFor(fixKind(p))
        val pass = password ?: savedPassword(p) ?: throw RouterException(FailReason.WRONG_PASSWORD, "no password")
        a.login(p.username, pass)
        setSignedOut(false)
        a
    }

    /**
     * The user's "try another way" tap: one more login with a given username, using the other variant of the
     * router's login (other request order, plain or hashed password on old pages, trimmed spaces).
     */
    suspend fun loginAlternate(p: RouterProfile, username: String, password: String): RouterAdapter = mutex.withLock {
        val a = adapterFor(fixKind(p))
        if (a is ZteH188aAdapter) a.alternate = true
        try { a.login(username.trim(), password) } finally { if (a is ZteH188aAdapter) a.alternate = false }
        setSignedOut(false)
        a
    }

    /** A profile saved as "other router" gets no app login; if the router's page shows it's a ZTE, switch it. */
    private suspend fun fixKind(p: RouterProfile): RouterProfile {
        if (p.adapterId != RouterKind.GENERIC.name) return p
        val g = RouterDetector.detect(p.host) ?: return p
        if (g.kind == RouterKind.GENERIC) return p
        store.updateRouters { l -> l.map { if (it.id == p.id) it.copy(adapterId = g.kind.name) else it } }
        reset()
        return p.copy(adapterId = g.kind.name)
    }

    /**
     * For background jobs: use the screen's session if it's signed in, otherwise sign in on a separate connection
     * with the saved password and sign that one out afterwards. So a job never signs the screen back in after the
     * user tapped «خروج», and never leaves an extra session open on the router.
     */
    suspend fun <T> withBackgroundSession(block: suspend (RouterAdapter) -> T): T? {
        val cur = current()
        if (cur != null && cur.loggedIn) return block(cur)
        val p = active() ?: return null
        val pass = savedPassword(p) ?: return null
        val kind = try { RouterKind.valueOf(p.adapterId) } catch (e: Exception) { RouterKind.GENERIC }
        // ZTE routers keep one admin session: a background sign-in would throw out the one the user is using
        // (in the app or in a browser), and repeated tries can lock sign-in. Only use a session that is already open.
        if (kind == RouterKind.ZTE_H188A || kind == RouterKind.ZTE_GENERIC) return null
        val a = RouterDetector.create(kind, p.host, store.settings.value.experimentalWrites)
        return try {
            mutex.withLock { a.login(p.username, pass) }
            block(a)
        } catch (e: RouterException) { null } finally { runCatching { a.logout() } }
    }

    /** What the last address check found, for the error details (addresses on the home network only). */
    @Volatile var lastReach: String = ""

    /**
     * Before signing in: checks that the saved router address answers over Wi-Fi. If it doesn't, but the Wi-Fi's own
     * gateway or 192.168.1.1 does, the saved address was old or wrong, so the router is switched to the one that answers.
     */
    suspend fun fixHost(): RouterProfile? {
        val p = active() ?: return null
        val uri = runCatching { android.net.Uri.parse(com.elgamal.wifimanager.router.RouterHttp.normalize(p.host)) }.getOrNull()
        val host = uri?.host.orEmpty()
        val https = uri?.scheme == "https"
        val port = uri?.port?.takeIf { it > 0 } ?: if (https) 443 else 80
        if (host.isNotEmpty() && com.elgamal.wifimanager.net.LanNet.reaches(host, port)) { lastReach = "addr:$host:$port=ok"; return p }
        val gw = com.elgamal.wifimanager.net.LanNet.gateway(context)
        for (c in listOfNotNull(gw, "192.168.1.1").distinct().filter { it != host }) {
            val newHost = when {
                com.elgamal.wifimanager.net.LanNet.reaches(c, 80) -> c
                com.elgamal.wifimanager.net.LanNet.reaches(c, 443) -> "https://$c"
                else -> null
            }
            if (newHost != null) {
                val fixed = p.copy(host = newHost)
                store.updateRouters { list -> list.map { if (it.id == p.id) fixed else it } }
                reset()
                lastReach = "addr:$host=no gw:${gw ?: "-"} now:$c=ok"
                return fixed
            }
        }
        lastReach = "addr:${host.ifEmpty { "empty" }}:$port=no gw:${gw ?: "-"}=no"
        return p
    }

    /** Make sure we are logged in (using the saved password). Used when the user asks for a change from the app. */
    suspend fun ensureLoggedIn(): RouterAdapter? {
        val p = active() ?: return null
        val a = adapterFor(p)
        if (a.loggedIn) return a
        if (signedOut) return null
        if (a is ZteH188aAdapter) {
            // This firmware scrambles the password in its own page script, so the app's own password login can't
            // match it and each try counts as a wrong password on the router. Sign in again the way the router page
            // does: first the session the page still holds, then the page itself with the saved password.
            if (runCatching { useBrowserSession(p) }.getOrDefault(false)) return current()?.takeIf { it.loggedIn }
            if (com.elgamal.wifimanager.ui.screens.WebLogin.busy) return null
            val pass = savedPassword(p) ?: return null
            if (System.currentTimeMillis() - quietFailedAt < 120_000) return null
            val fp = runCatching { fixHost() }.getOrNull() ?: p
            val r = runCatching {
                com.elgamal.wifimanager.ui.screens.WebLogin.signIn(context, com.elgamal.wifimanager.router.RouterHttp.normalize(fp.host), fp.username, pass) {
                    useBrowserSession(active() ?: fp)
                }
            }.getOrNull()
            if (r is com.elgamal.wifimanager.ui.screens.WebLogin.Outcome.Ok) { quietFailedAt = 0L; return current()?.takeIf { it.loggedIn } }
            quietFailedAt = System.currentTimeMillis()
            lastQuietOutcome = r
            return null
        }
        // Other routers: sign in again quietly with the saved password.
        savedPassword(p)?.let { pass -> runCatching { login(p, pass) }.getOrNull()?.let { return it } }
        return null
    }

    /** What the last quiet sign-in through the router page ran into, for the sign-in card to explain. */
    @Volatile var lastQuietOutcome: com.elgamal.wifimanager.ui.screens.WebLogin.Outcome? = null

    /** Drops the session the app holds and signs in again from scratch, for a command the router kept turning down. */
    suspend fun freshSession(): RouterAdapter? {
        if (signedOut) return null
        (current() as? ZteH188aAdapter)?.loggedIn = false
        quietFailedAt = 0L
        return ensureLoggedIn()
    }

    /** The sign-in card's own try when it opens: same as a quiet re-login, but never skipped because of an earlier failure. */
    suspend fun signInWithSaved(): RouterAdapter? { quietFailedAt = 0L; return ensureLoggedIn() }

    /** Called every minute or so while the app is open: keeps the session open, and reopens it if the router closed it. */
    suspend fun keepAlive(): Boolean {
        if (signedOut) return false
        val a = current() ?: return false
        if (com.elgamal.wifimanager.ui.screens.WebLogin.busy) return true // a sign-in is running: leave the router alone
        if (a.loggedIn && runCatching { a.keepAlive() }.getOrDefault(true)) return true
        return ensureLoggedIn() != null
    }

    suspend fun useBrowserSession(p: RouterProfile): Boolean {
        val a = adapterFor(fixKind(p))
        val ok = a is ZteH188aAdapter && a.useBrowserSession()
        if (ok) setSignedOut(false)
        return ok
    }

    /** Keep the very first Wi-Fi settings so the user can go back to them later. */
    fun snapshotBeforeChange(p: RouterProfile, cfg: WifiConfig) {
        if (store.snapshots.value.any { it.routerId == p.id && it.networkId == cfg.id }) return
        store.addSnapshot(WifiSnapshot(p.id, System.currentTimeMillis(), cfg.id, cfg.ssid, cfg.password?.let { SecretBox.encrypt(it) }, cfg.hidden))
    }

    fun snapshots(p: RouterProfile) = store.snapshots.value.filter { it.routerId == p.id }

    // ---------- guest network with a password that expires ----------

    fun newGuestPassword(): String = PasswordCheck.generate(12)

    fun startGuest(p: RouterProfile, cfg: WifiConfig, password: String, hours: Int) {
        val now = System.currentTimeMillis()
        store.setGuest(GuestSession(p.id, cfg.id, cfg.ssid, SecretBox.encrypt(password), now, now + hours * 3_600_000L))
    }

    /** Called by the background job when the guest time is over. Returns true if the router was changed. */
    suspend fun expireGuest(): Boolean {
        val g = store.guest.value ?: return false
        if (g.closed || System.currentTimeMillis() < g.expiresAt) return false
        val ok = withBackgroundSession { a ->
            if (Capability.GUEST in a.capabilities) {
                try {
                    a.setWifi(g.wifiId, null, PasswordCheck.generate(16), null, null, false)
                    true
                } catch (e: Exception) { false }
            } else false
        } ?: false
        store.setGuest(g.copy(closed = ok))
        return ok
    }
}
