package com.elgamal.wifimanager.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Runs one router write from inside the router's own page, in a hidden page that uses the same signed-in session.
 * The request goes through the page's own request code (jQuery when the page has it), so it carries whatever the
 * router's own Apply button adds. Nothing is shown to the user and nothing else on the router is touched.
 */
object WebExec {
    private val RUN = Mutex()
    /** When the hidden page last failed: it isn't tried again for 3 minutes, so a tap never waits on it twice. */
    @Volatile private var failedAt = 0L

    fun install(ctx: Context) {
        com.elgamal.wifimanager.router.WebPoster.impl = { base, view, tag, form -> post(ctx.applicationContext, base, view, tag, form) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun post(ctx: Context, base: String, view: String, tag: String, form: Map<String, String>): String? = RUN.withLock {
        if (WebLogin.busy) return@withLock null
        if (System.currentTimeMillis() - failedAt < 180_000) return@withLock null
        val lan = com.elgamal.wifimanager.router.CertPins.isLanHost(runCatching { android.net.Uri.parse(base).host }.getOrNull())
        val run: suspend () -> String? = { postLocked(ctx, base, view, tag, form) }
        val out = withTimeoutOrNull(20_000) { runCatching { if (lan) com.elgamal.wifimanager.net.LanNet.onWifi(ctx) { run() } else run() }.getOrNull() }
        val code = out?.substringBefore('|')?.toIntOrNull()
        if (code == null || code !in 200..299) failedAt = System.currentTimeMillis()
        out
    }

    private suspend fun postLocked(ctx: Context, base: String, view: String, tag: String, form: Map<String, String>): String? = withContext(Dispatchers.Main) {
        val closing = java.util.concurrent.atomic.AtomicBoolean(false)
        val wv = runCatching { WebView(android.view.ContextThemeWrapper(ctx, android.R.style.Theme_Material_Light_NoActionBar)) }.getOrNull() ?: return@withContext null
        try {
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            wv.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            runCatching { CookieManager.getInstance().setAcceptCookie(true) }
            val w = 1080; val h = 2000
            wv.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            wv.layout(0, 0, w, h)
            val loaded = CompletableDeferred<Unit>()
            wv.webViewClient = object : WebViewClient() {
                // after the write, the hidden page must not reach the router again (closing it could log the session out)
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                    if (closing.get()) WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null
                override fun onPageFinished(view: WebView?, url: String?) { if (url != null && !url.startsWith("about:")) loaded.complete(Unit) }
            }
            wv.loadUrl(base.trimEnd('/') + "/")
            withTimeoutOrNull(9_000) { loaded.await() } ?: return@withContext null
            delay(1500) // let the page's own scripts (and any request hooks) load
            val data = JSONObject(form as Map<*, *>).toString()
            val js = """
(function(){
 window.__rw=null;
 var V=${JSONObject.quote(view)}, T=${JSONObject.quote(tag)}, D=$data;
 function req(m,u,d,cb){
  var jq=window.jQuery;
  try{ if(jq&&jq.ajax){ jq.ajax({url:u,type:m,data:d,cache:false,dataType:'text',complete:function(x){cb(x.status,x.responseText||'');}}); return; } }catch(e){}
  var x=new XMLHttpRequest(); x.open(m,u,true); x.setRequestHeader('X-Requested-With','XMLHttpRequest');
  if(m=='POST') x.setRequestHeader('Content-Type','application/x-www-form-urlencoded; charset=UTF-8');
  x.onloadend=function(){cb(x.status,x.responseText||'');};
  var s=null; if(d){var a=[];for(var k in d){a.push(encodeURIComponent(k)+'='+encodeURIComponent(d[k]));} s=a.join('&');}
  x.send(s);
 }
 function tok(b){ var m=/<_sessionTOKEN>([^<]+)<\/_sessionTOKEN>/.exec(b); if(m)return m[1]; m=/_sessionTmpToken\s*=\s*"([^"]*)"/.exec(b); if(!m)return null;
  return m[1].replace(/\\x([0-9a-fA-F]{2})/g,function(_,h){return String.fromCharCode(parseInt(h,16));}); }
 req('GET','/?_type=menuView&_tag='+V+'&Menu3Location=0',null,function(s,b){
  var t=tok(b); if(t!==null && D.hasOwnProperty('_sessionTOKEN')) D._sessionTOKEN=t;
  var done=function(how){ return function(s2,b2){ window.__rw=s2+'|['+how+'] '+String(b2).substring(0,4000); }; };
  // the router's own page signs every change with its asyEncode(sha256(body)) (IntegCheck): do exactly that
  var jq=window.jQuery, enc=window.asyEncode, sha=window.sha256;
  if(jq&&jq.ajax&&typeof enc=='function'&&typeof sha=='function'){
   var a=[],tk=null; for(var k in D){ if(k=='_sessionTOKEN'){tk=D[k];continue;} a.push(k+'='+encodeURIComponent(D[k])); }
   var body=a.join('&'); if(tk!==null) body+='&_sessionTOKEN='+tk;
   var cb=done('page signed');
   try{ jq.ajax({url:'/?_type=menuData&_tag='+T,type:'POST',data:body,processData:false,cache:false,dataType:'text',
    contentType:'application/x-www-form-urlencoded; charset=UTF-8',headers:{'Check':enc(sha(body))},
    complete:function(x){cb(x.status,x.responseText||'');}}); return; }catch(e){}
  }
  req('POST','/?_type=menuData&_tag='+T,D,done('page unsigned'));
 });
 return 'started';
})()
""".trimIndent()
            wv.evaluateJavascript(js, null)
            var out: String? = null
            for (i in 0 until 16) {
                delay(500)
                val r = CompletableDeferred<String?>()
                wv.evaluateJavascript("window.__rw") { v -> r.complete(v) }
                val v = withTimeoutOrNull(2_000) { r.await() }
                if (v != null && v != "null") { out = runCatching { org.json.JSONArray("[$v]").getString(0) }.getOrNull(); break }
            }
            out
        } catch (e: Throwable) {
            null
        } finally {
            closing.set(true)
            runCatching { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy() }
        }
    }
}
