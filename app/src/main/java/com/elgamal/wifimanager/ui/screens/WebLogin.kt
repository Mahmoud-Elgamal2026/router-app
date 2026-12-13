package com.elgamal.wifimanager.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock

/**
 * Signs in exactly like the router page does in a browser, without showing that page: a hidden WebView loads the
 * router's own login page, types the username and password into it and presses its login button, so the router's
 * own script handles whatever password scrambling this firmware uses. Nothing is drawn on screen, so a phone whose
 * WebView draws the page black or white doesn't matter. The password stays in memory only.
 */
object WebLogin {
    sealed class Outcome {
        object Ok : Outcome()
        data class NoPage(val detail: String) : Outcome()
        data class NoForm(val shape: String) : Outcome()
        data class Rejected(val pageMessage: String, val shape: String = "") : Outcome()
        /** The router answered on https with its own certificate, which the phone doesn't trust by itself. */
        data class Cert(val host: String, val fingerprint: String) : Outcome()
    }

    fun webViewVersion(ctx: Context): String =
        runCatching { WebViewCompat.getCurrentWebViewPackage(ctx)?.let { "${it.packageName} ${it.versionName}" } }.getOrNull() ?: "?"

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun signIn(ctx: Context, url: String, user: String, pass: String, signedIn: suspend () -> Boolean): Outcome =
        RUN.withLock {
            // The router is on the home Wi-Fi: tie the hidden page to Wi-Fi, or Android may send it over mobile data.
            val lan = com.elgamal.wifimanager.router.CertPins.isLanHost(runCatching { android.net.Uri.parse(url).host }.getOrNull())
            if (lan) com.elgamal.wifimanager.net.LanNet.onWifi(ctx) { signInLocked(ctx, url, user, pass, signedIn) }
            else signInLocked(ctx, url, user, pass, signedIn)
        }

    private suspend fun signInLocked(ctx: Context, url: String, user: String, pass: String, signedIn: suspend () -> Boolean): Outcome = withContext(Dispatchers.Main) {
        val closing = java.util.concurrent.atomic.AtomicBoolean(false)
        val wv = try {
            WebView(android.view.ContextThemeWrapper(ctx, android.R.style.Theme_Material_Light_NoActionBar))
        } catch (e: Throwable) {
            return@withContext Outcome.NoPage("WebView: ${e.javaClass.simpleName}")
        }
        val loaded = CompletableDeferred<String?>()
        current = loaded
        try {
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.javaScriptCanOpenWindowsAutomatically = true
            wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            wv.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            runCatching {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
            }
            // Put the page behind the app's own screen, fully transparent and untouchable: the router page then runs
            // as if it were shown (some pages only build their form when visible), but the user never sees it.
            val root = (ctx as? android.app.Activity)?.findViewById<android.view.ViewGroup>(android.R.id.content)
            wv.alpha = 0f
            wv.isFocusable = false
            wv.isClickable = false
            wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (root != null) {
                root.addView(wv, 0, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
            } else {
                val w = 1080; val h = 2000
                wv.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                wv.layout(0, 0, w, h)
            }
            // What happened while loading (no addresses' contents, no values): shown in the error details.
            val events = ArrayList<String>()
            fun ev(e: String) { if (events.size < 12) events.add(e) }
            val routerHost = runCatching { android.net.Uri.parse(url).host }.getOrNull()
            var cert: Outcome.Cert? = null
            var authTries = 0
            wv.webViewClient = object : WebViewClient() {
                // Once the sign-in is done, the hidden page must not reach the router again: closing it could
                // otherwise send the router's own "log out" and end the session the app just took over.
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                    if (closing.get()) WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null
                override fun onPageStarted(view: WebView?, u: String?, favicon: android.graphics.Bitmap?) { ev("start:" + short(u)) }
                override fun onPageFinished(view: WebView?, u: String?) {
                    ev("done:" + short(u))
                    // A fresh WebView can report its empty starting page as "finished" before the router page arrives:
                    // only the router page itself counts.
                    if (u != null && !u.startsWith("about:")) current.complete(null)
                }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame != false) {
                        ev("err:${error?.errorCode ?: ""}")
                        current.complete("${error?.errorCode ?: ""} ${error?.description ?: ""}".trim())
                    }
                }
                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, resp: android.webkit.WebResourceResponse?) {
                    if (request?.isForMainFrame == true) ev("http:${resp?.statusCode ?: ""}")
                }
                override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler?, error: android.net.http.SslError?) {
                    val h = runCatching { android.net.Uri.parse(error?.url).host }.getOrNull()
                    val fp = com.elgamal.wifimanager.router.CertPins.fingerprint(error?.certificate)
                    ev("ssl:${error?.primaryError ?: ""}")
                    if (h != null && h == routerHost && com.elgamal.wifimanager.router.CertPins.isTrusted(h, fp)) { handler?.proceed(); return }
                    handler?.cancel()
                    if (h == null || h != routerHost) return
                    if (fp != null && com.elgamal.wifimanager.router.CertPins.isLanHost(h)) cert = Outcome.Cert(h, fp)
                    current.complete("ssl")
                }
                override fun onReceivedHttpAuthRequest(view: WebView?, handler: android.webkit.HttpAuthHandler?, host: String?, realm: String?) {
                    ev("auth")
                    // A router that asks for its username and password the old way (a browser pop-up): answer once.
                    if (authTries++ == 0 && host != null && host == routerHost) handler?.proceed(user, pass) else handler?.cancel()
                }
                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    current.complete("renderer stopped"); return true
                }
            }
            // The router's page sometimes doesn't answer the first time (busy, or still holding an old session):
            // ask again, then try the same address over the other of http / https, before giving up.
            var loadedRef = loaded
            var lastUrl = url
            suspend fun waitLoad(u: String, ms: Long): String? {
                ev("load:" + short(u)); lastUrl = u
                wv.loadUrl(u)
                return withTimeoutOrNull(ms) { loadedRef.await() } ?: if (!loadedRef.isCompleted) NO_ANSWER else null
            }
            var err = waitLoad(url, 25_000)
            // -8 timed out, -6 couldn't connect, -2 host not found, -7 connection lost: worth one more try each way.
            fun noConnect(e: String?) = e != null && (e.startsWith("-8") || e.startsWith("-6") || e.startsWith("-2") || e.startsWith("-7"))
            if (noConnect(err)) err = NO_ANSWER
            if (err == NO_ANSWER) {
                if (alreadyInNow(signedIn)) return@withContext Outcome.Ok
                val other = otherScheme(url)
                for ((u, ms) in listOfNotNull(url to 20_000L, other?.let { it to 20_000L })) {
                    runCatching { wv.stopLoading() }
                    delay(1500)
                    val d = CompletableDeferred<String?>()
                    loadedRef = d; current = d
                    err = waitLoad(u, ms)
                    if (noConnect(err)) err = NO_ANSWER
                    if (err != NO_ANSWER) break
                }
                if (err == NO_ANSWER) {
                    if (alreadyInNow(signedIn)) return@withContext Outcome.Ok
                    return@withContext Outcome.NoPage(t25 + " " + com.elgamal.wifimanager.net.LanNet.describe(ctx) + " " + reachNote(url) + " " + events.joinToString(" "))
                }
            }
            if (err == "ssl") {
                cert?.let { return@withContext it }
                return@withContext Outcome.NoPage("https certificate problem " + events.joinToString(" "))
            }
            if (err != null) return@withContext Outcome.NoPage(err + " " + com.elgamal.wifimanager.net.LanNet.describe(ctx) + " " + events.joinToString(" "))
            // Still on the empty starting page: ask for the router page once more.
            if ((wv.url ?: "").let { it.isEmpty() || it.startsWith("about:") }) {
                ev("reload")
                wv.loadUrl(lastUrl)
                delay(8000)
            }

            // The login form is built by script: wait for it, then fill it and press the router's own login button.
            var res: String? = null
            // If the router page is already signed in (a session from earlier), there is no form: use that session.
            suspend fun alreadyIn(): Boolean {
                runCatching { CookieManager.getInstance().flush() }
                return runCatching { signedIn() }.getOrDefault(false)
            }
            for (i in 0 until 25) {
                res = wv.js(loginScript(user, pass))
                if (res == "clicked" || res == "submitted" || res == "nobutton") break
                if (res == "nofield" && (i == 3 || i == 12) && alreadyIn()) return@withContext Outcome.Ok
                delay(800)
            }
            if (res != "clicked" && res != "submitted") {
                if (alreadyIn()) return@withContext Outcome.Ok
                return@withContext Outcome.NoForm(runCatching { wv.js(PAGE_SHAPE) }.getOrNull().orEmpty().take(400) + " ev=" + events.joinToString(" "))
            }
            // Some routers take a while after Login; and once the page has left its login form it has signed in,
            // so keep trying to take over that session a little longer instead of calling the password wrong.
            for (wait in listOf(2500L, 3000L, 4000L, 5000L, 6000L, 8000L)) {
                delay(wait)
                runCatching { CookieManager.getInstance().flush() }
                if (runCatching { signedIn() }.getOrDefault(false)) return@withContext Outcome.Ok
                val formGone = runCatching { wv.js(HAS_PASSWORD_BOX) }.getOrNull()?.contains("no") == true
                if (!formGone && wait >= 5000L) {
                    val msg = runCatching { wv.js(PAGE_MESSAGE) }.getOrNull()?.replace("\n", " ")?.trim()?.trim('"').orEmpty()
                    if (msg.isNotEmpty()) return@withContext Outcome.Rejected(msg, runCatching { wv.js(PAGE_SHAPE) }.getOrNull().orEmpty().take(300))
                }
            }
            val formGone = runCatching { wv.js(HAS_PASSWORD_BOX) }.getOrNull()?.contains("no") == true
            if (formGone) return@withContext Outcome.NoPage("signed in on the page, but the app could not use that session " + events.joinToString(" "))
            Outcome.Rejected(runCatching { wv.js(PAGE_MESSAGE) }.getOrNull()?.replace("\n", " ")?.trim().orEmpty(), runCatching { wv.js(PAGE_SHAPE) }.getOrNull().orEmpty().take(300))
        } finally {
            closing.set(true)
            runCatching { wv.evaluateJavascript(NEUTER, null) }
            runCatching { (wv.parent as? android.view.ViewGroup)?.removeView(wv) }
            runCatching { wv.stopLoading(); wv.destroy() }
        }
    }

    private const val t25 = "no answer in 65 s"

    /** Whether the address answers a plain connection over Wi-Fi: tells a dead address apart from a page that won't load. */
    private suspend fun reachNote(url: String): String {
        val u = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return "tcp:?"
        val h = u.host ?: return "tcp:nohost"
        val port = u.port.takeIf { it > 0 } ?: if (u.scheme == "https") 443 else 80
        val ok = com.elgamal.wifimanager.net.LanNet.reaches(h, port)
        val gw = com.elgamal.wifimanager.net.LanNet.gateway()
        return "tcp:$port=" + (if (ok) "ok" else "no") + " gw:" + (gw ?: "-")
    }
    private const val NO_ANSWER = "\u0000noanswer"

    /** The deferred the page callbacks complete; replaced when the page is asked for again. */
    @Volatile private var current = CompletableDeferred<String?>()

    /** Only one hidden sign-in page at a time: two would fight over the router's single admin session. */
    private val RUN = kotlinx.coroutines.sync.Mutex()

    private suspend fun alreadyInNow(signedIn: suspend () -> Boolean): Boolean {
        runCatching { CookieManager.getInstance().flush() }
        return runCatching { signedIn() }.getOrDefault(false)
    }

    /** http://x/ <-> https://x/ for a router on the home network, null otherwise. */
    private fun otherScheme(url: String): String? = when {
        url.startsWith("https://") -> "http://" + url.removePrefix("https://")
        url.startsWith("http://") -> "https://" + url.removePrefix("http://")
        else -> null
    }

    /** True while a sign-in page is working, so background checks leave the router alone meanwhile. */
    val busy: Boolean get() = RUN.isLocked

    /** "yes" while the page still shows a visible password box (the login form), "no" once it has moved on. */
    private const val HAS_PASSWORD_BOX = "(function(){function vis(e){return e.offsetWidth>0||e.offsetHeight>0||e.getClientRects().length>0;}" +
        "function docs(d,o){o.push(d);var f=d.querySelectorAll('frame,iframe');for(var i=0;i<f.length;i++){try{var c=f[i].contentDocument;if(c)docs(c,o);}catch(x){}}return o;}" +
        "var all=docs(document,[]);for(var k=0;k<all.length;k++){var l=all[k].querySelectorAll('input[type=password]');for(var i=0;i<l.length;i++)if(vis(l[i]))return 'yes';}return 'no';})()"

    /** Silences the page before it is closed: no unload handlers, no more requests from it. */
    private const val NEUTER = """(function(){function n(w){try{w.onbeforeunload=null;w.onunload=null;w.onpagehide=null;
var X=w.XMLHttpRequest&&w.XMLHttpRequest.prototype;if(X){X.open=function(){};X.send=function(){};}
w.fetch=function(){return new Promise(function(){});};if(w.navigator)w.navigator.sendBeacon=function(){return true;};
['beforeunload','unload','pagehide','visibilitychange'].forEach(function(e){w.addEventListener(e,function(ev){ev.stopImmediatePropagation();},true);});
for(var i=0;i<w.frames.length;i++)n(w.frames[i]);}catch(e){}}n(window);})();"""

    /** Scheme and path only (no query), for the error details. */
    private fun short(u: String?): String = runCatching {
        android.net.Uri.parse(u).let {
            // A home-network address (192.168.x.x) says nothing private and shows which address was tried.
            val h = it.host?.takeIf { x -> com.elgamal.wifimanager.router.CertPins.isLanHost(x) }?.let { x -> "//$x" } ?: ""
            (it.scheme ?: "") + ":" + h + (it.path ?: "")
        }
    }.getOrDefault("?").take(40)
}
