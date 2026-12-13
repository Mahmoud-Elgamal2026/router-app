package com.elgamal.wifimanager.data

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A backup file of what the app remembers (routers with their passwords, device names, settings, rooms map),
 * so nothing is lost if the app is removed and installed again.
 *
 * The phone's own key (Android Keystore) is erased with the app, so the file can't use it. Instead the whole content
 * is encrypted with a password the user picks (PBKDF2-SHA256 + AES-256-GCM). Without that password the file is useless.
 * Nothing in the file is plain text except the format name and the encryption parameters.
 */
object Backup {
    private const val FORMAT = "rawtary-backup"
    private const val ITER = 210_000
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Content(
        val savedAt: Long,
        val appVersion: String,
        val settings: AppSettings,
        val telegramToken: String? = null,
        val routers: List<RouterProfile>,
        /** router id -> password (only inside the encrypted file) */
        val passwords: Map<String, String> = emptyMap(),
        val devices: List<KnownDevice> = emptyList(),
        val survey: SurveyData = SurveyData(),
        val pauseRules: List<PauseRule> = emptyList(),
        val priority: PriorityDevice? = null
    )

    class WrongPassword : Exception()
    class NotABackup : Exception()

    fun build(store: Store, appVersion: String): Content {
        val routers = store.routers.value
        val pw = routers.mapNotNull { r -> SecretBox.decrypt(r.encPassword)?.let { r.id to it } }.toMap()
        val s = store.settings.value
        return Content(
            savedAt = System.currentTimeMillis(), appVersion = appVersion,
            settings = s.copy(telegramTokenEnc = null),
            telegramToken = SecretBox.decrypt(s.telegramTokenEnc),
            routers = routers.map { it.copy(encPassword = null) },
            passwords = pw,
            devices = store.devices.value,
            survey = store.survey.value,
            pauseRules = store.pauseRules.value,
            priority = store.priority.value
        )
    }

    fun encrypt(c: Content, password: String): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITER), GCMParameterSpec(128, iv))
        cipher.updateAAD(FORMAT.toByteArray())
        val data = cipher.doFinal(json.encodeToString(c).toByteArray(Charsets.UTF_8))
        val o = JSONObject()
            .put("format", FORMAT).put("v", 1).put("iter", ITER)
            .put("salt", b64(salt)).put("iv", b64(iv)).put("data", b64(data))
        return o.toString().toByteArray(Charsets.UTF_8)
    }

    fun decrypt(file: ByteArray, password: String): Content {
        val o = runCatching { JSONObject(String(file, Charsets.UTF_8)) }.getOrNull() ?: throw NotABackup()
        if (o.optString("format") != FORMAT) throw NotABackup()
        val iter = o.optInt("iter", ITER).coerceIn(10_000, 2_000_000)
        val salt = unb64(o.optString("salt")); val iv = unb64(o.optString("iv")); val data = unb64(o.optString("data"))
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iter), GCMParameterSpec(128, iv))
            cipher.updateAAD(FORMAT.toByteArray())
            cipher.doFinal(data)
        } catch (e: javax.crypto.AEADBadTagException) { throw WrongPassword() }
        return runCatching { json.decodeFromString<Content>(String(plain, Charsets.UTF_8)) }.getOrNull() ?: throw NotABackup()
    }

    /** Puts the backup back. Passwords are encrypted again with this phone's own key. */
    fun restore(store: Store, c: Content) {
        store.updateRouters { c.routers.map { r -> r.copy(encPassword = c.passwords[r.id]?.let { SecretBox.encrypt(it) }) } }
        store.updateSettings { c.settings.copy(telegramTokenEnc = c.telegramToken?.let { SecretBox.encrypt(it) }) }
        store.updateDevices { c.devices }
        store.updateSurvey { c.survey }
        store.updatePauseRules { c.pauseRules }
        store.setPriority(c.priority)
    }

    private fun key(password: String, salt: ByteArray, iter: Int): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val k = f.generateSecret(PBEKeySpec(password.toCharArray(), salt, iter, 256)).encoded
        return SecretKeySpec(k, "AES")
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray = runCatching { Base64.decode(s, Base64.NO_WRAP) }.getOrNull() ?: throw NotABackup()
}
