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

    /** True after the user taps «خروج»; until then the app keeps itself signed in to the router. */
    @Volatile var signedOut = false
        private set
    fun markSignedOut() { signedOut = true }

    suspend fun login(p: RouterProfile, password: String?): RouterAdapter = mutex.withLock {
        val a = adapterFor(fixKind(p))
        val pass = password ?: savedPassword(p) ?: throw RouterException(FailReason.WRONG_PASSWORD, "no password")
        a.login(p.username, pass)
        signedOut = false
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
        signedOut = false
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

    /** Make sure we are logged in (using the saved password). Used when the user asks for a change from the app. */
    suspend fun ensureLoggedIn(): RouterAdapter? {
        val p = active() ?: return null
        val a = adapterFor(p)
        if (a.loggedIn) return a
        if (signedOut) return null
        // The router closed the session by itself: sign in again quietly, with the saved password,
        // or with the sign-in the router page inside the app still holds.
        savedPassword(p)?.let { pass -> runCatching { login(p, pass) }.getOrNull()?.let { return it } }
        if (a is ZteH188aAdapter && runCatching { a.useBrowserSession() }.getOrDefault(false)) return a
        return null
    }

    /** Called every minute or so while the app is open: keeps the session open, and reopens it if the router closed it. */
    suspend fun keepAlive(): Boolean {
        if (signedOut) return false
        val a = current() ?: return false
        if (a.loggedIn && runCatching { a.keepAlive() }.getOrDefault(true)) return true
        return ensureLoggedIn() != null
    }

    suspend fun useBrowserSession(p: RouterProfile): Boolean {
        val a = adapterFor(fixKind(p))
        val ok = a is ZteH188aAdapter && a.useBrowserSession()
        if (ok) signedOut = false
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
