@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.elgamal.wifimanager.router.PageAssistant
import com.elgamal.wifimanager.router.RouterHttp
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import kotlinx.coroutines.launch

private enum class Problem { SLOW, ERROR, BLANK, CRASHED }

/** Reports "blank" when the loaded page has no visible text and no elements. */
private const val BLANK_CHECK =
    "(function(){var b=document.body;if(!b)return 'blank';var f=document.getElementsByTagName('frame').length+document.getElementsByTagName('iframe').length;" +
    "return (b.innerText.trim().length==0&&b.children.length==0&&f==0)?'blank':'ok';})()"

/** "blank" when nothing on the page can be seen (no text, no boxes, no pictures, no frames), even if it has hidden parts. */
private const val VISIBLE_CHECK =
    "(function(){function vis(e){return e.offsetWidth>0||e.offsetHeight>0;}var b=document.body;if(!b)return 'blank:nobody';" +
    "var t=(b.innerText||'').trim().length;var n=0;var a=document.querySelectorAll('input,button,a,img,frame,iframe,canvas,svg');" +
    "for(var i=0;i<a.length;i++)if(vis(a[i]))n++;return (t==0&&n==0)?('blank:'+b.children.length+':'+document.readyState):'ok';})()"

/** Details typed on the Router screen for the one automatic sign-in on the router's own page. Kept in memory only. */
object PendingLogin {
    var user: String = ""
    var pass: String = ""
    var remember: Boolean = false
    fun clear() { user = ""; pass = "" }
}

/**
 * Fills the router's own login form and presses its login button, so the router's own script does the sign-in
 * (whatever hashing or encryption this firmware uses). Returns: clicked, submitted, nofield or nobutton.
 */
internal fun loginScript(user: String, pass: String, click: Boolean = true): String {
    val u = org.json.JSONObject.quote(user)
    val pw = org.json.JSONObject.quote(pass)
    return """
(function(u,p){
 function vis(e){return !!e && !e.disabled && (e.offsetWidth>0||e.offsetHeight>0||e.getClientRects().length>0);}
 function docs(d,out){out.push(d);var f=d.querySelectorAll('frame,iframe');for(var i=0;i<f.length;i++){try{var c=f[i].contentDocument;if(c)docs(c,out);}catch(x){}}return out;}
 function pick(d,ids,sel,test){var hid=null;for(var k=0;k<ids.length;k++){var e=d.getElementById(ids[k]);if(e){if(vis(e))return e;if(!hid)hid=e;}}
  var l=d.querySelectorAll(sel),any=null;for(var i=0;i<l.length;i++){if(test&&!test(l[i]))continue;if(vis(l[i]))return l[i];if(!any)any=l[i];}return hid||any;}
 var all=docs(document,[]),pw=null,dd=document;
 for(var di=0;di<all.length&&!pw;di++){pw=pick(all[di],['Frm_Password','Password','password','txtPwd','pwd'],'input[type=password]');if(pw)dd=all[di];}
 if(!pw) return 'nofield';
 var us=pick(dd,['Frm_Username','Username','username','txtUser','user'],'input[type=text],input[type=email],input:not([type])');
 function setv(e,v){try{e.focus();}catch(x){}try{var ds=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');ds.set.call(e,v);}catch(x){e.value=v;}
  ['keydown','keypress','input','keyup','change','blur'].forEach(function(n){try{e.dispatchEvent(n.indexOf('key')==0?new KeyboardEvent(n,{bubbles:true}):new Event(n,{bubbles:true}));}catch(x){}});}
 if(!CLICK){if(pw.value)return 'filled';if(us&&us!==pw&&!us.value)setv(us,u);setv(pw,p);return 'filled';}
 if(us&&us!==pw) setv(us,u); setv(pw,p);
 var b=pick(dd,['LoginId','loginBtn','login','btnLogin'],'input[type=submit],input[type=button],button,a',function(x){var t=((x.value||'')+' '+(x.innerText||x.textContent||'')).toLowerCase();return /log ?in|sign ?in|دخول|تسجيل/.test(t);});
 if(b){b.click();return 'clicked';}
 if(pw.form){pw.form.submit();return 'submitted';}
 return 'nobutton';
})($u,$pw)
""".trimIndent().replace("!CLICK", if (click) "false" else "true")
}

/** What the page has, for the error report: address, title, frames and input fields (types, ids and names only, never values). */
internal const val PAGE_SHAPE =
    "(function(){function docs(d,o){o.push(d);var f=d.querySelectorAll('frame,iframe');for(var i=0;i<f.length;i++){try{var c=f[i].contentDocument;if(c)docs(c,o);}catch(x){o.push(null);}}return o;}" +
    "var all=docs(document,[]),out=[];out.push('url='+location.pathname+location.search.substring(0,40));out.push('title='+(document.title||'').substring(0,40));" +
    "out.push('ready='+document.readyState);out.push('docs='+all.length);var fr=document.querySelectorAll('frame,iframe');for(var i=0;i<fr.length&&i<4;i++)out.push('frame:'+(fr[i].getAttribute('src')||'').substring(0,40));" +
    "var n=0;all.forEach(function(d){if(!d){out.push('frame:blocked');return;}var l=d.querySelectorAll('input,button');for(var i=0;i<l.length&&n<12;i++,n++){var e=l[i];out.push((e.tagName=='BUTTON'?'button':(e.type||'text'))+'#'+(e.id||'')+'.'+(e.name||''));}});" +
    "out.push('text='+((document.body&&document.body.innerText)||'').trim().length);return out.join(' ');})()"

/** Makes the page use its normal light colours even if the phone is in dark mode. */
internal const val FORCE_LIGHT =
    "(function(){try{var s=document.createElement('style');s.textContent=':root{color-scheme:light only !important}';" +
    "(document.head||document.documentElement).appendChild(s);document.documentElement.style.colorScheme='light';}catch(e){}})()"

/** The text the router's login page shows after a failed try (wrong password, locked, another user), if any. */
internal const val PAGE_MESSAGE =
    "(function(){function vis(e){return e.offsetWidth>0||e.offsetHeight>0||e.getClientRects().length>0;}" +
    "var out=[];var els=document.querySelectorAll('[id*=err],[id*=Err],[class*=err],[class*=Err],[id*=tip],[class*=tip],[id*=msg],[class*=msg],[id*=Msg],[class*=warn]');" +
    "for(var i=0;i<els.length&&out.length<3;i++){var t=(els[i].innerText||els[i].textContent||'').trim();if(t&&t.length<200&&vis(els[i])&&out.indexOf(t)<0)out.push(t);}" +
    "return out.join(' | ');})()"

internal suspend fun WebView.js(script: String): String? = kotlinx.coroutines.suspendCancellableCoroutine { c ->
    try { evaluateJavascript(script) { r ->
        val v = r?.let { raw -> runCatching { org.json.JSONArray("[$raw]").opt(0)?.takeIf { it != org.json.JSONObject.NULL }?.toString() }.getOrNull() }
        if (c.isActive) c.resumeWith(Result.success(v))
    } }
    catch (e: Exception) { if (c.isActive) c.resumeWith(Result.success(null)) }
}

/** Values the router page should be filled with; set by the Router screen before opening the page. */
object PendingWrite {
    var title: String = ""
    var values: Map<PageAssistant.Field, String> = emptyMap()
}

/**
 * The router's own admin page inside the app. Used to sign in when the native login doesn't work on this firmware,
 * and to change settings: the app fills the fields, the user checks them and presses the router's own Apply/Save.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RouterWebScreen(vm: MainViewModel, back: () -> Unit, task: String?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile = vm.wa.routers.active()
    val base = RouterHttp.normalize(profile?.host ?: vm.link.value.gateway ?: "192.168.1.1")
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    var detail by remember { mutableStateOf("") }
    var slow by remember { mutableStateOf(false) }
    var softwareDraw by remember { mutableStateOf(false) }
    var viewKey by remember { mutableIntStateOf(0) }
    var crashes by remember { mutableIntStateOf(0) }
    var consoleErr by remember { mutableStateOf("") }
    val auto = task == "autologin"
    var autoTried by remember { mutableStateOf(false) }
    var filledOnce by remember { mutableStateOf(false) }
    var autoState by remember { mutableStateOf(if (auto) "working" else "") }
    var pageMsg by remember { mutableStateOf("") }
    var showPage by remember { mutableStateOf(!auto) }
    var lastUrl by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var blankInfo by remember { mutableStateOf("") }
    // Keep the router page on Wi-Fi while this screen is open, even when Android prefers mobile data.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val undo = if (com.elgamal.wifimanager.router.CertPins.isLanHost(runCatching { android.net.Uri.parse(base).host }.getOrNull())) com.elgamal.wifimanager.net.LanNet.bindWhileOpen(ctx) else ({})
        onDispose { undo() }
    }
    fun startAutoLogin(view: WebView) {
        if (!auto || autoTried || PendingLogin.pass.isEmpty()) return
        autoTried = true
        scope.launch {
            var res: String? = null
            // The login page builds its form with script, so wait for the password box to appear.
            for (i in 0 until 12) {
                res = view.js(loginScript(PendingLogin.user, PendingLogin.pass))
                if (res == "clicked" || res == "submitted" || res == "nobutton") break
                delay(800)
            }
            if (res != "clicked" && res != "submitted") { autoState = "nofield"; showPage = true; return@launch }
            for (wait in listOf(2500L, 3000L, 4000L, 5000L)) {
                delay(wait)
                val ok = profile != null && runCatching { vm.wa.routers.useBrowserSession(profile) }.getOrDefault(false)
                if (ok) {
                    val l = vm.link.value
                    runCatching {
                        vm.wa.routers.saveProfile(profile!!.label, com.elgamal.wifimanager.router.RouterKind.valueOf(profile.adapterId), profile.host,
                            PendingLogin.user, if (PendingLogin.remember) PendingLogin.pass else null, PendingLogin.remember, l, profile.id)
                    }
                    PendingLogin.clear()
                    autoState = "ok"
                    vm.refreshRouter(); back()
                    return@launch
                }
            }
            pageMsg = runCatching { view.js(PAGE_MESSAGE) }.getOrNull()?.replace("\n", " ")?.trim().orEmpty()
            autoState = "failed"
        }
    }
    val openInBrowser = {
        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(base))) }
        Unit
    }
    LaunchedEffect(viewKey) {
        slow = false
        delay(15_000)
        if (loading && problem == null) slow = true
        // Finished but nothing to see after 15 s: say so instead of leaving a white page.
        if (!loading && problem == null && !auto) {
            val r = web?.js(VISIBLE_CHECK)?.trim('"')
            if (r != null && r.startsWith("blank")) { blankInfo = r; problem = Problem.BLANK }
        }
    }

    val values: Map<PageAssistant.Field, String> = remember(task) {
        when {
            task == null || task == "login" -> emptyMap()
            task.startsWith("channel:") -> mapOf(PageAssistant.Field.CHANNEL to task.removePrefix("channel:"))
            task.startsWith("block:") -> mapOf(PageAssistant.Field.MAC to task.removePrefix("block:"), PageAssistant.Field.NAME to "blocked")
            task == "apply" -> PendingWrite.values
            else -> emptyMap()
        }
    }
    val hint = when {
        auto -> when (autoState) {
            "nofield" -> t("ما لقيتش خانة الباسورد في صفحة الراوتر. اكتبه فيها بنفسك، وبعد ما تدخل اضغط «تم، سجلت دخول».", "Couldn't find the password box on the router page. Type it there yourself, then tap \"Done, I'm signed in\".")
            "failed" -> t("كتبت الباسورد في صفحة الراوتر ودوست دخول، بس الراوتر ما دخلش. بص على الصفحة تحت: لو مكتوب إن الباسورد غلط، اكتبه صح فيها بنفسك، وبعد ما تدخل اضغط «تم، سجلت دخول».", "I typed the password on the router page and pressed login, but it didn't sign in. Look at the page below: if it says the password is wrong, type it there yourself, then tap \"Done, I'm signed in\".")
            else -> t("بدخل بالباسورد اللي كتبته في صفحة الراوتر نفسها، استنى ثواني...", "Signing in with your password on the router's own page, a few seconds...")
        }
        task == "login" -> t("سجّل دخول عادي في صفحة الراوتر (كلمة السر اللي على ضهر الراوتر). بعدها اضغط «تم».", "Sign in on the router page as usual (password from the router's sticker). Then tap \"Done\".")
        task?.startsWith("channel:") == true -> t("افتح من قايمة الراوتر: الشبكة ← WLAN ← إعدادات متقدمة (أو Basic)، وبعدين اضغط «املا الخانات» وبعدها زرار «تطبيق» في صفحة الراوتر.", "In the router menu open Network → WLAN → Advanced (or Basic), then tap \"Fill fields\" and press the router's own Apply.")
        task?.startsWith("block:") == true -> t("عنوان الجهاز اتنسخ. افتح من قايمة الراوتر: الأمان ← فلتر MAC (أو Parental Control)، اختار إضافة، وبعدين اضغط «املا الخانات» (أو الصق العنوان) وبعدها «تطبيق» في صفحة الراوتر.", "In the router menu open Security → MAC Filter (or Parental Control), choose Add, then tap \"Fill fields\" and press the router's Apply.")
        task == "apply" -> t("افتح صفحة «${PendingWrite.title}» في قايمة الراوتر (الشبكة ← WLAN ← إعدادات SSID)، اضغط «املا الخانات»، راجع، واضغط «تطبيق» في صفحة الراوتر.", "Open \"${PendingWrite.title}\" in the router menu (Network → WLAN → SSID settings), tap \"Fill fields\", check, and press the router's Apply.")
        else -> null
    }

    SubScreen(t("صفحة الراوتر", "Router page"), back, scroll = false, actions = {
        IconButton(onClick = { problem = null; detail = ""; slow = false; loading = true; viewKey++ }) { Icon(Icons.Filled.Refresh, t("تحديث", "Reload")) }
        IconButton(onClick = { openInBrowser() }) { Icon(Icons.Filled.OpenInBrowser, t("افتح في المتصفح", "Open in browser")) }
    }) {
        if (hint != null && (!auto || showPage)) AppCard {
            Text(hint, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                if (task == "login" || auto) PrimaryButton(t("تم، سجلت دخول", "Done, I'm signed in")) {
                    scope.launch {
                        val ok = profile != null && vm.wa.routers.useBrowserSession(profile)
                        if (ok) { vm.refreshRouter(); back() } else note = "x"
                    }
                }
                if (values.isNotEmpty()) PrimaryButton(t("املا الخانات", "Fill fields")) {
                    web?.evaluateJavascript(PageAssistant.fillScript(values, pressApply = false)) { res ->
                        val r = PageAssistant.parse(res)
                        note = when {
                            r == null -> "?"
                            r.missing.isEmpty() -> "ok"
                            else -> "missing:" + r.missing.joinToString(", ")
                        }
                    }
                }
            }
            note?.let { n ->
                Text(
                    when {
                        n == "ok" -> t("اتملت. راجعها واضغط «تطبيق» أو «Apply» في صفحة الراوتر.", "Filled. Check them and press the router's Apply.")
                        n == "x" -> t("التطبيق لسه مش شايف إنك داخل. اتأكد إنك سجلت دخول وشايف صفحة الإعدادات، ودوس «تم» تاني. لو فضلت كده، انسخ التقرير من شاشة الراوتر وابعتهولي.", "The app can't see a signed-in session yet. Make sure you're signed in and see the settings page, then tap Done again. If it stays like this, copy the report from the router screen and send it.")
                        n.startsWith("missing:") -> t("مش لاقي الخانات دي في الصفحة المفتوحة: ${n.removePrefix("missing:")}. افتح الصفحة الصح وجرب تاني.", "Couldn't find these fields on the open page: ${n.removePrefix("missing:")}. Open the right page and try again.")
                        else -> t("ما قدرتش أقرا الصفحة.", "Couldn't read the page.")
                    },
                    color = if (n == "ok") Good else Warn, fontWeight = FontWeight.Medium
                )
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.fillMaxSize()) {
            key(viewKey) {
                AndroidView(
                    factory = { c ->
                        val wv = try {
                            // The WebView takes "dark mode" from the app's dark theme and asks the router page for dark colours;
                            // the router page doesn't support that, so its text came out invisible (black on black, then white on white).
                            // Give it a light theme so the page draws exactly like in Chrome.
                            WebView(android.view.ContextThemeWrapper(c, android.R.style.Theme_Material_Light_NoActionBar))
                        } catch (e: Throwable) {
                            // No working WebView on this phone (missing or updating): show the error card instead of closing the app.
                            problem = Problem.ERROR; detail = "WebView: ${e.javaClass.simpleName}"; loading = false
                            return@AndroidView android.widget.FrameLayout(c)
                        }
                        wv.apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            // The app theme is dark; without these some phones (HyperOS/MIUI) paint the page black.
                            setBackgroundColor(android.graphics.Color.WHITE)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { isForceDarkAllowed = false }
                            runCatching {
                                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    @Suppress("DEPRECATION")
                                    settings.forceDark = WebSettings.FORCE_DARK_OFF
                                }
                            }
                            if (softwareDraw) setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            runCatching {
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(m: android.webkit.ConsoleMessage?): Boolean {
                                    if (m?.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) consoleErr = (m.message() ?: "").take(160)
                                    return true
                                }
                                override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress; if (newProgress >= 100) loading = false }
                            }
                            webViewClient = object : WebViewClient() {
                                // Learn this router's page names (names only) so the app can read the same pages itself.
                                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                                    runCatching { com.elgamal.wifimanager.router.PageMap.record(request?.url?.toString()) }
                                    return null
                                }
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    loading = true; problem = null; lastUrl = url ?: ""
                                }
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    loading = false; slow = false
                                    runCatching { CookieManager.getInstance().flush() }
                                    runCatching { view?.evaluateJavascript(FORCE_LIGHT, null) }
                                    if (view != null) startAutoLogin(view)
                                    // Normal router page: put the saved username and password in the boxes, so only Login is left.
                                    if (!auto && view != null && !filledOnce) {
                                        val pf = profile; val pw = pf?.let { runCatching { vm.wa.routers.savedPassword(it) }.getOrNull() }
                                        if (pf != null && !pw.isNullOrEmpty()) scope.launch {
                                            for (i in 0 until 10) {
                                                if (view.js(loginScript(pf.username, pw, click = false))?.contains("filled") == true) { filledOnce = true; break }
                                                delay(800)
                                            }
                                        }
                                    }
                                    // A page that "finished" but has nothing in it is the black/blank case: say so.
                                    if (!auto) view?.evaluateJavascript(BLANK_CHECK) { r ->
                                        if (r?.trim('"') == "blank" && problem == null) { blankInfo = "blank:empty"; problem = Problem.BLANK }
                                    }
                                    // The router's page fills itself with script; if nothing shows a few seconds later, it's the white-page case.
                                    if (!auto && view != null) scope.launch {
                                        delay(5000)
                                        val r = view.js(VISIBLE_CHECK)?.trim('"')
                                        if (r != null && r.startsWith("blank") && problem == null && web === view) { blankInfo = r; problem = Problem.BLANK }
                                    }
                                }
                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                    if (request?.isForMainFrame != false) {
                                        loading = false
                                        problem = Problem.ERROR
                                        detail = "${error?.errorCode ?: ""} ${error?.description ?: ""}".trim()
                                    }
                                }
                                override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler?, error: android.net.http.SslError?) {
                                    // Only a certificate the user chose to trust for their own router (on the sign-in screen) is accepted.
                                    val h = runCatching { android.net.Uri.parse(error?.url).host }.getOrNull()
                                    if (com.elgamal.wifimanager.router.CertPins.isTrusted(h, com.elgamal.wifimanager.router.CertPins.fingerprint(error?.certificate))) { handler?.proceed(); return }
                                    handler?.cancel()
                                    loading = false
                                    problem = Problem.ERROR
                                    detail = "https certificate"
                                }
                                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                                    if (request?.isForMainFrame == true) {
                                        loading = false
                                        problem = Problem.ERROR
                                        detail = "HTTP ${errorResponse?.statusCode ?: ""}"
                                    }
                                }
                                override fun onRenderProcessGone(view: WebView?, detail2: RenderProcessGoneDetail?): Boolean {
                                    // The page engine crashed: take this WebView out and build a fresh one (twice at most) instead of closing the app.
                                    runCatching { (view?.parent as? ViewGroup)?.removeView(view) }
                                    runCatching { view?.destroy() }
                                    web = null
                                    problem = Problem.CRASHED
                                    crashes++
                                    if (crashes <= 2) { softwareDraw = true; viewKey++ } else if (!auto) openInBrowser()
                                    return true
                                }
                            }
                            runCatching { loadUrl(base) }
                            web = this
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { v -> if (v is WebView) runCatching { v.stopLoading(); v.destroy() } }
                )
            }
            if (auto && !showPage && problem == null) {
                // The sign-in runs in the router's own page underneath; on some phones that page draws black, so cover it.
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppCard {
                        if (autoState == "working") {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(t("بسجّل دخول للراوتر بنفس طريقة صفحته في المتصفح...", "Signing in to the router the same way its page does in the browser..."), fontWeight = FontWeight.Medium)
                        } else {
                            Text(t("الراوتر ما دخلش.", "The router didn't sign in."), fontWeight = FontWeight.Medium, color = Warn)
                            if (pageMsg.isNotBlank()) Text(t("صفحة الراوتر بتقول: ", "The router page says: ") + pageMsg)
                            Text(t("اتأكد من اسم المستخدم والباسورد (نفس اللي بتكتبهم في كروم)، وارجع جرّب. أو افتح الصفحة في المتصفح.",
                                "Check the username and password (the same ones you use in Chrome) and try again, or open the page in the browser."),
                                style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                                PrimaryButton(t("ارجع وجرّب", "Back and retry")) { back() }
                                SecondaryButton(t("افتح في المتصفح", "Open in browser")) { openInBrowser() }
                            }
                            SecondaryButton(t("اعرض صفحة الراوتر", "Show router page")) { showPage = true }
                        }
                    }
                }
            }
            val shown = problem ?: if (slow) Problem.SLOW else null
            if (shown != null) {
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppCard {
                        Text(
                            when (shown) {
                                Problem.SLOW -> t("صفحة الراوتر مش بترد لسه.", "The router page isn't answering yet.")
                                Problem.ERROR -> t("صفحة الراوتر ما فتحتش جوه التطبيق.", "The router page didn't open inside the app.")
                                Problem.BLANK -> t("الصفحة فتحت بس طالعة فاضية.", "The page opened but came out blank.")
                                Problem.CRASHED -> t("عارض الصفحة وقف، فتحته من جديد.", "The page viewer stopped; it was restarted.")
                            },
                            fontWeight = FontWeight.Medium
                        )
                        val net = com.elgamal.wifimanager.net.LanNet.describe(ctx)
                        Text(
                            when {
                                net.contains("no-wifi") -> t("الموبايل مش متوصّل بواي فاي دلوقتي. وصّله بواي فاي البيت واضغط «جرّب تاني».",
                                    "The phone isn't on Wi-Fi right now. Connect to the home Wi-Fi and tap \"Try again\".")
                                shown == Problem.BLANK -> t("الراوتر بعت الصفحة بس ما ظهرش فيها حاجة. ده بيحصل لما تكون صفحة الراوتر مفتوحة في كروم أو على جهاز تاني (الراوتر بيسمح بدخول واحد بس)، أو لما التطبيق لسه داخل الراوتر من ورا. اقفل صفحة الراوتر في أي مكان تاني، استنى دقيقة، واضغط «جرّب تاني». لو لسه بيضا، جرّب «شكل عرض تاني».",
                                    "The router sent the page but nothing appeared. This happens when the router page is open in Chrome or on another device (it allows one sign-in), or the app is signed in in the background. Close the router page everywhere else, wait a minute and tap \"Try again\". If it stays white, try \"Other display mode\".")
                                net.contains("wifi-no-internet") -> t("الواي فاي ده أندرويد شايفه من غير نت، فممكن يبعت على الموبايل داتا. اقفل الموبايل داتا دقيقة واضغط «جرّب تاني».",
                                    "Android thinks this Wi-Fi has no internet, so it may use mobile data. Turn mobile data off for a minute and tap \"Try again\".")
                                else -> t("اتأكد إنك على واي فاي البيت (مش داتا الموبايل)، وجرّب «شكل عرض تاني». لو لسه، افتحها في المتصفح وسجل دخول هناك.",
                                    "Make sure you're on the home Wi-Fi (not mobile data) and try \"Other display mode\". If it still fails, open it in the browser and sign in there.")
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (consoleErr.isNotBlank()) Text("JS: $consoleErr", style = MaterialTheme.typography.labelSmall, color = Warn)
                        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelSmall, color = Warn)
                        Text(base, style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            PrimaryButton(t("جرّب تاني", "Try again")) { problem = null; detail = ""; slow = false; loading = true; viewKey++ }
                            SecondaryButton(t("شكل عرض تاني", "Other display mode")) {
                                softwareDraw = !softwareDraw; problem = null; detail = ""; slow = false; loading = true; viewKey++
                            }
                        }
                        val report = "WebView: " + WebLogin.webViewVersion(ctx) + "\n" + com.elgamal.wifimanager.net.LanNet.describe(ctx) +
                            "\npage: $shown ${detail.ifBlank { blankInfo }} progress:$progress soft:$softwareDraw\nurl: " +
                            (runCatching { android.net.Uri.parse(lastUrl).let { it.scheme + ":" + it.path } }.getOrNull() ?: "") +
                            (if (consoleErr.isNotBlank()) "\nJS: $consoleErr" else "")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton(t("افتح في المتصفح", "Open in browser")) { openInBrowser() }
                            SecondaryButton(t("انسخ التفاصيل", "Copy details")) {
                                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("router page", report))
                            }
                        }
                    }
                }
            }
        }
    }
}
