package com.elgamal.wifimanager.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.elgamal.wifimanager.data.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Updates the app.
 * First choice: the public releases repo (router-app-releases), which holds only version.json and the APKs,
 * so no token is needed.
 * Fallback while that repo isn't public yet: the private code repo's releases with a read-only token the user saved.
 * No token is built into the APK. The token is stored encrypted (Android Keystore) and only sent to api.github.com.
 */
object Updater {
    const val REPO = "Mahmoud-Elgamal2026/router-app"
    private const val API = "https://api.github.com/repos/$REPO"
    const val PUBLIC_REPO = "Mahmoud-Elgamal2026/router-app-releases"
    private const val RAW = "https://raw.githubusercontent.com/$PUBLIC_REPO/main"
    private const val PREFS = "updater"
    private const val KEY_TOKEN = "token_enc"

    data class Release(val version: String, val notes: String, val assetUrl: String, val size: Long, val public: Boolean = false)

    sealed class Check {
        object NoToken : Check()
        object BadToken : Check()
        object NoAccess : Check()
        data class UpToDate(val version: String) : Check()
        data class Available(val release: Release) : Check()
        data class Failed(val detail: String) : Check()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasToken(ctx: Context) = !prefs(ctx).getString(KEY_TOKEN, null).isNullOrEmpty()
    fun saveToken(ctx: Context, token: String) { prefs(ctx).edit().putString(KEY_TOKEN, SecretBox.encrypt(token.trim())).apply() }
    fun clearToken(ctx: Context) { prefs(ctx).edit().remove(KEY_TOKEN).apply() }
    private fun token(ctx: Context) = SecretBox.decrypt(prefs(ctx).getString(KEY_TOKEN, null))

    @Suppress("DEPRECATION")
    private fun selfInfo(ctx: Context, flags: Int = 0): PackageInfo = ctx.packageManager.getPackageInfo(ctx.packageName, flags)

    @Suppress("DEPRECATION")
    private fun code(pi: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()

    fun currentVersion(ctx: Context): String = selfInfo(ctx).versionName ?: "?"

    /** "1.1.19" > "1.1.18" */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private sealed class Pub {
        data class Found(val check: Check) : Pub()
        object NotThere : Pub()      // repo still private or file missing
        data class NetError(val detail: String) : Pub()
    }

    /** Reads version.json from the public releases repo. No token. */
    private fun checkPublic(ctx: Context): Pub = try {
        val req = Request.Builder().url("$RAW/version.json?t=${System.currentTimeMillis() / 60000}")
            .header("Cache-Control", "no-cache").build()
        client.newCall(req).execute().use { r ->
            if (r.code == 404 || r.code == 403 || r.code == 401) return Pub.NotThere
            if (!r.isSuccessful) return Pub.NetError("HTTP ${r.code}")
            val j = JSONObject(r.body?.string().orEmpty())
            val version = j.optString("versionName").removePrefix("v")
            val apk = j.optString("apk")
            // Only a plain file inside this repo's apk/ folder.
            if (version.isBlank() || !apk.startsWith("apk/") || !apk.endsWith(".apk", true) || apk.contains("..") || apk.contains("//"))
                return Pub.NetError("bad version.json")
            val local = currentVersion(ctx)
            val remoteCode = j.optLong("versionCode", 0)
            val newer = if (remoteCode > 0) remoteCode > code(selfInfo(ctx)) else isNewer(version, local)
            Pub.Found(if (newer) Check.Available(Release(version, j.optString("notes"), "$RAW/$apk", j.optLong("size", 0), public = true)) else Check.UpToDate(local))
        }
    } catch (e: Exception) {
        Pub.NetError(e.javaClass.simpleName)
    }

    suspend fun check(ctx: Context): Check = withContext(Dispatchers.IO) {
        val pub = checkPublic(ctx)
        if (pub is Pub.Found) return@withContext pub.check
        val tok = token(ctx) ?: return@withContext if (pub is Pub.NetError) Check.Failed(pub.detail) else Check.NoToken
        try {
            val req = Request.Builder().url("$API/releases/latest")
                .header("Authorization", "Bearer $tok")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()
            client.newCall(req).execute().use { r ->
                when (r.code) {
                    401 -> return@withContext Check.BadToken
                    403, 404 -> return@withContext Check.NoAccess
                }
                if (!r.isSuccessful) return@withContext Check.Failed("HTTP ${r.code}")
                val j = JSONObject(r.body?.string().orEmpty())
                val version = j.optString("tag_name").removePrefix("v")
                val assets = j.optJSONArray("assets")
                var url: String? = null; var size = 0L
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk", true)) { url = a.optString("url"); size = a.optLong("size"); break }
                }
                if (version.isBlank() || url.isNullOrBlank()) return@withContext Check.Failed("no apk in latest release")
                val local = currentVersion(ctx)
                if (isNewer(version, local)) Check.Available(Release(version, j.optString("body"), url, size)) else Check.UpToDate(local)
            }
        } catch (e: Exception) {
            Check.Failed(e.javaClass.simpleName)
        }
    }

    /** Downloads the APK to the app's own cache. The token goes to api.github.com only: OkHttp drops it on the redirect to the file host. */
    suspend fun download(ctx: Context, rel: Release, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val tok = if (rel.public) null else (token(ctx) ?: error("no token"))
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "Router.apk")
        val part = File(dir, "Router.apk.part")
        val req = Request.Builder().url(rel.assetUrl).apply {
            if (tok != null) header("Authorization", "Bearer $tok").header("Accept", "application/octet-stream")
        }.build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val body = r.body ?: error("empty")
            val total = body.contentLength().takeIf { it > 0 } ?: rel.size
            body.byteStream().use { input ->
                part.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024); var done = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        out.delete(); if (!part.renameTo(out)) error("rename")
        out
    }

    @Suppress("DEPRECATION")
    private fun certs(pi: PackageInfo?): Set<String> {
        if (pi == null) return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            pi.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else pi.signatures
        val md = { b: ByteArray -> MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) } }
        return sigs?.map { md(it.toByteArray()) }?.toSet().orEmpty()
    }

    enum class Verify { OK, NOT_THIS_APP, NOT_NEWER, OTHER_KEY, UNREADABLE }

    /** Checks the downloaded file is this app, newer, and signed with the same key, before handing it to Android. */
    @Suppress("DEPRECATION")
    fun verify(ctx: Context, file: File): Verify {
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pi = ctx.packageManager.getPackageArchiveInfo(file.absolutePath, flag) ?: return Verify.UNREADABLE
        if (pi.packageName != ctx.packageName) return Verify.NOT_THIS_APP
        if (code(pi) <= code(selfInfo(ctx))) return Verify.NOT_NEWER
        val theirs = certs(pi)
        val mine = certs(selfInfo(ctx, flag))
        // Android itself refuses an update signed with another key; this only explains it before the installer opens.
        if (theirs.isNotEmpty() && mine.isNotEmpty() && theirs.intersect(mine).isEmpty()) return Verify.OTHER_KEY
        return Verify.OK
    }

    fun canInstall(ctx: Context): Boolean = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** Opens Android's "install unknown apps" switch for this app. */
    fun openInstallPermission(ctx: Context) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    fun install(ctx: Context, file: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }
}
