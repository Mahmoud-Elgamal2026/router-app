package com.elgamal.wifimanager.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
        data class Rejected(val pageMessage: String) : Outcome()
    }

    fun webViewVersion(ctx: Context): String =
        runCatching { WebViewCompat.getCurrentWebViewPackage(ctx)?.let { "${it.packageName} ${it.versionName}" } }.getOrNull() ?: "?"

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun signIn(ctx: Context, url: String, user: String, pass: String, signedIn: suspend () -> Boolean): Outcome = withContext(Dispatchers.Main) {
        val wv = try {
            WebView(android.view.ContextThemeWrapper(ctx, android.R.style.Theme_Material_Light_NoActionBar))
        } catch (e: Throwable) {
            return@withContext Outcome.NoPage("WebView: ${e.javaClass.simpleName}")
        }
        val loaded = CompletableDeferred<String?>()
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
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, u: String?) { loaded.complete(null) }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame != false) loaded.complete("${error?.errorCode ?: ""} ${error?.description ?: ""}".trim())
                }
                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    loaded.complete("renderer stopped"); return true
                }
            }
            wv.loadUrl(url)
            val err = withTimeoutOrNull(15_000) { loaded.await() }
                ?: if (!loaded.isCompleted) return@withContext Outcome.NoPage(t15) else null
            if (err != null) return@withContext Outcome.NoPage(err)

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
                return@withContext Outcome.NoForm(runCatching { wv.js(PAGE_SHAPE) }.getOrNull().orEmpty().take(400))
            }
            for (wait in listOf(2500L, 3000L, 4000L, 5000L)) {
                delay(wait)
                runCatching { CookieManager.getInstance().flush() }
                if (runCatching { signedIn() }.getOrDefault(false)) return@withContext Outcome.Ok
            }
            Outcome.Rejected(runCatching { wv.js(PAGE_MESSAGE) }.getOrNull()?.replace("\n", " ")?.trim().orEmpty())
        } finally {
            runCatching { (wv.parent as? android.view.ViewGroup)?.removeView(wv) }
            runCatching { wv.stopLoading(); wv.destroy() }
        }
    }

    private const val t15 = "no answer in 15 s"
}
