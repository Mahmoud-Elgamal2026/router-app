@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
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
        task == "login" -> t("سجّل دخول عادي في صفحة الراوتر (كلمة السر اللي على ضهر الراوتر). بعدها اضغط «تم».", "Sign in on the router page as usual (password from the router's sticker). Then tap \"Done\".")
        task?.startsWith("channel:") == true -> t("افتح من قايمة الراوتر: الشبكة ← WLAN ← إعدادات متقدمة (أو Basic)، وبعدين اضغط «املا الخانات» وبعدها زرار «تطبيق» في صفحة الراوتر.", "In the router menu open Network → WLAN → Advanced (or Basic), then tap \"Fill fields\" and press the router's own Apply.")
        task?.startsWith("block:") == true -> t("افتح من قايمة الراوتر: الأمان ← فلتر MAC (أو Parental Control)، اختار إضافة، وبعدين اضغط «املا الخانات» وبعدها «تطبيق» في صفحة الراوتر.", "In the router menu open Security → MAC Filter (or Parental Control), choose Add, then tap \"Fill fields\" and press the router's Apply.")
        task == "apply" -> t("افتح صفحة «${PendingWrite.title}» في قايمة الراوتر (الشبكة ← WLAN ← إعدادات SSID)، اضغط «املا الخانات»، راجع، واضغط «تطبيق» في صفحة الراوتر.", "Open \"${PendingWrite.title}\" in the router menu (Network → WLAN → SSID settings), tap \"Fill fields\", check, and press the router's Apply.")
        else -> null
    }

    SubScreen(t("صفحة الراوتر", "Router page"), back, scroll = false, actions = {
        IconButton(onClick = { web?.reload() }) { Icon(Icons.Filled.Refresh, t("تحديث", "Reload")) }
        IconButton(onClick = {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(base)))
        }) { Icon(Icons.Filled.OpenInBrowser, t("افتح في المتصفح", "Open in browser")) }
    }) {
        if (hint != null) AppCard {
            Text(hint, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                if (task == "login") PrimaryButton(t("تم، سجلت دخول", "Done, I'm signed in")) {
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
        AndroidView(
            factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { loading = true }
                        override fun onPageFinished(view: WebView?, url: String?) { loading = false; CookieManager.getInstance().flush() }
                    }
                    loadUrl(base)
                    web = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}
