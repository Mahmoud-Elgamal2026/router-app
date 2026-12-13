package com.elgamal.wifimanager.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.elgamal.wifimanager.R
import com.elgamal.wifimanager.data.AppSettings
import com.elgamal.wifimanager.data.SecretBox
import com.elgamal.wifimanager.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object Notifier {
    const val CH_DEVICES = "devices"
    const val CH_INTERNET = "internet"
    const val CH_GENERAL = "general"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val ar = isArabic(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_DEVICES, if (ar) "أجهزة جديدة" else "New devices", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_INTERNET, if (ar) "انقطاع الإنترنت" else "Internet down", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_GENERAL, if (ar) "تنبيهات عامة" else "General", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun isArabic(context: Context): Boolean =
        (context.applicationContext as? com.elgamal.wifimanager.app.WifiApp)?.store?.settings?.value?.language != "en"

    fun notify(context: Context, channel: String, id: Int, title: String, text: String, route: String? = null, actions: List<Pair<String, String>> = emptyList()) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            route?.let { putExtra("route", it) }
        }
        val pi = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_router)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .apply {
                // A button on the notification opens the app straight at that screen (for example: block this device).
                actions.forEachIndexed { i, (label, r) ->
                    val ai = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra("route", r)
                    }
                    addAction(0, label, PendingIntent.getActivity(context, id * 10 + i + 1, ai, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                }
            }
            .build()
        try { NotificationManagerCompat.from(context).notify(id, n) } catch (_: SecurityException) {}
    }

    private val http by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build() }

    /** Optional: the same alert to the user's own Telegram bot. */
    suspend fun telegram(settings: AppSettings, text: String): Boolean = withContext(Dispatchers.IO) {
        if (!settings.telegramEnabled) return@withContext false
        val token = SecretBox.decrypt(settings.telegramTokenEnc) ?: return@withContext false
        val chat = settings.telegramChatId ?: return@withContext false
        sendTelegram(token, chat, text)
    }

    suspend fun sendTelegram(token: String, chatId: String, text: String): Boolean = withContext(Dispatchers.IO) {
        if (!Regex("^[0-9]{5,}:[A-Za-z0-9_-]{20,}$").matches(token.trim())) return@withContext false
        try {
            val body = FormBody.Builder().add("chat_id", chatId.trim()).add("text", text).build()
            http.newCall(Request.Builder().url("https://api.telegram.org/bot${token.trim()}/sendMessage").post(body).build())
                .execute().use { it.isSuccessful }
        } catch (e: Exception) { false }
    }

    suspend fun alert(context: Context, settings: AppSettings, channel: String, id: Int, title: String, text: String, route: String? = null, actions: List<Pair<String, String>> = emptyList()) {
        notify(context, channel, id, title, text, route, actions)
        telegram(settings, "$title\n$text")
    }
}
