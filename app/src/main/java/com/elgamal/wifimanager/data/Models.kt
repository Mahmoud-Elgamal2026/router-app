package com.elgamal.wifimanager.data

import kotlinx.serialization.Serializable

@Serializable
data class KnownDevice(
    /** MAC when known, otherwise "ip:<address>" */
    val key: String,
    val ip: String? = null,
    val mac: String? = null,
    val customName: String? = null,
    val lastName: String? = null,
    val vendor: String? = null,
    val firstSeen: Long = 0,
    val lastSeen: Long = 0,
    val trusted: Boolean = false
)

@Serializable
data class SpeedResult(
    val time: Long,
    val downMbps: Double,
    val upMbps: Double,
    val pingMs: Double,
    val jitterMs: Double,
    val gatewayPingMs: Double? = null,
    val server: String? = null,
    val ssid: String? = null,
    val scheduled: Boolean = false
)

@Serializable
data class RouterProfile(
    val id: String,
    val label: String,
    val adapterId: String,
    val host: String,
    val username: String = "admin",
    /** encrypted with the Android Keystore, never stored in plain text */
    val encPassword: String? = null,
    val useHttps: Boolean = false,
    /** used to switch automatically when the phone joins this network */
    val ssidHint: String? = null,
    val gatewayHint: String? = null
)

@Serializable
data class WifiSnapshot(
    val routerId: String,
    val time: Long,
    val networkId: String,
    val ssid: String,
    val encPassword: String?,
    val hidden: Boolean?
)

@Serializable
data class SurveyRoomData(
    val id: String,
    val name: String,
    val x: Int,
    val y: Int,
    val avgRssi: Double? = null,
    val minRssi: Int? = null,
    val maxRssi: Int? = null,
    val samples: Int = 0,
    val bestBssid: String? = null,
    val linkMbps: Int? = null,
    val measuredAt: Long = 0,
    val hasRouter: Boolean = false,
    val hasAp: Boolean = false
)

@Serializable
data class SurveyData(
    val rooms: List<SurveyRoomData> = emptyList(),
    val gridW: Int = 6,
    val gridH: Int = 6,
    val cellMeters: Double = 3.0,
    val ssid: String? = null
)

@Serializable
data class Outage(val start: Long, val end: Long? = null)

@Serializable
data class AppSettings(
    /** "ar" (default) or "en"; "" = follow the phone */
    val language: String = "ar",
    /** "dark" (default), "light" or "system" */
    val theme: String = "dark",
    val newDeviceAlerts: Boolean = true,
    val internetDownAlerts: Boolean = true,
    val scheduledSpeedTests: Boolean = false,
    val speedTestEveryHours: Int = 3,
    val monitorEveryMinutes: Int = 15,
    val dataBundleGb: Double = 0.0,
    val dataCycleStartDay: Int = 1,
    val dataWarnPercent: Int = 80,
    val activeRouterId: String? = null,
    val lastDataWarnCycle: String? = null,
    /** let the app change router settings directly (not through the router's own page). Off by default. */
    val experimentalWrites: Boolean = false,
    val guestHours: Int = 4,
    val telegramEnabled: Boolean = false,
    /** encrypted with the Android Keystore */
    val telegramTokenEnc: String? = null,
    val telegramChatId: String? = null,
    val onboarded: Boolean = false
)

/** Pause a device's internet on a schedule (for example the kids' tablet from 22:00 to 07:00). */
@Serializable
data class PauseRule(
    val id: String,
    val mac: String,
    val name: String,
    /** 1 = Monday ... 7 = Sunday */
    val days: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7),
    val startMinute: Int = 22 * 60,
    val endMinute: Int = 7 * 60,
    val enabled: Boolean = true,
    /** what the app last applied: true = paused */
    val appliedPaused: Boolean? = null
)

/** A guest network opened by the app, with a password that expires by itself. */
@Serializable
data class GuestSession(
    val routerId: String,
    val wifiId: String,
    val ssid: String,
    val encPassword: String,
    val startedAt: Long,
    val expiresAt: Long,
    val closed: Boolean = false
)

@Serializable
data class PriorityDevice(val mac: String, val name: String)
