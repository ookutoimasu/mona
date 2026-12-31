package com.example.connect

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/**
 * Single configurable default Firebase Realtime Database URL for Mona Connect.
 * Leave empty to configure at runtime in Settings -> Mona Connect -> Advanced.
 */
const val DEFAULT_FIREBASE_RTDB_URL = "https://mona-e8158-default-rtdb.europe-west1.firebasedatabase.app"

const val MONA_CONNECT_NSD_SERVICE_TYPE = "_monaconnect._tcp."
const val MONA_CONNECT_HEARTBEAT_MS = 20_000L
const val MONA_CONNECT_ONLINE_THRESHOLD_MS = 65_000L

const val MONA_FIREBASE_RTDB_RULES_SNIPPET = """{
  "rules": {
    "rooms": {
      "${'$'}roomKey": {
        ".read": "${'$'}roomKey.length >= 11",
        ".write": "${'$'}roomKey.length >= 11"
      }
    }
  }
}"""

enum class MonaDeviceFormFactor {
    PHONE,
    TABLET;

    companion object {
        fun fromWire(value: String?): MonaDeviceFormFactor =
            if (value.equals("TABLET", ignoreCase = true)) TABLET else PHONE

        fun detectLocal(context: Context): MonaDeviceFormFactor {
            val smallestWidthDp = context.resources.configuration.smallestScreenWidthDp
            val layoutMask = context.resources.configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK
            return if (smallestWidthDp >= 600 || layoutMask >= Configuration.SCREENLAYOUT_SIZE_LARGE) {
                TABLET
            } else {
                PHONE
            }
        }
    }
}

data class MonaPeerDevice(
    val deviceId: String,
    val name: String,
    val type: MonaDeviceFormFactor = MonaDeviceFormFactor.PHONE,
    val lastSeenMs: Long = 0L,
    val localHost: String? = null,
    val localPort: Int = 0,
    val lanToken: String? = null,
    val isPlaying: Boolean = false,
    val currentTrackSummary: String = "",
    val isOnlineCloud: Boolean = false,
    val isSameWifi: Boolean = false,
) {
    val hasDirectLanEndpoint: Boolean
        get() = isSameWifi && !localHost.isNullOrBlank() && localPort in 1..65535 && !lanToken.isNullOrBlank()
}

data class MonaQueueItemPayload(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val driveFileId: String? = null,
    val localStreamUrl: String? = null,
    val artUrl: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        if (!driveFileId.isNullOrBlank()) put("driveFileId", driveFileId)
        if (!localStreamUrl.isNullOrBlank()) put("localStreamUrl", localStreamUrl)
        if (!artUrl.isNullOrBlank()) put("artUrl", artUrl)
    }

    companion object {
        fun fromJson(obj: JSONObject?): MonaQueueItemPayload? {
            if (obj == null) return null
            val id = obj.optString("id").trim()
            val title = obj.optString("title").trim()
            if (id.isBlank() && title.isBlank()) return null
            val rawStream = obj.optString("localStreamUrl").takeIf { it.isNotBlank() }
            val safeStream = rawStream?.takeIf { MonaConnectSecurity.isPrivateLanHttpUrl(it) }
            val rawArt = obj.optString("artUrl").takeIf { it.isNotBlank() }
            val safeArt = rawArt?.takeIf { MonaConnectSecurity.isPrivateLanHttpUrl(it) }
            return MonaQueueItemPayload(
                id = id.ifBlank { "remote_${title.hashCode()}" },
                title = title.ifBlank { "Unknown Track" },
                artist = obj.optString("artist").ifBlank { "Unknown Artist" },
                album = obj.optString("album"),
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                driveFileId = obj.optString("driveFileId").takeIf { it.isNotBlank() },
                localStreamUrl = safeStream,
                artUrl = safeArt,
            )
        }
    }
}

object MonaCommandType {
    const val LOAD_QUEUE = "LOAD_QUEUE"
    const val PLAY = "PLAY"
    const val PAUSE = "PAUSE"
    const val SEEK = "SEEK"
    const val NEXT = "NEXT"
    const val PREV = "PREV"
    const val JUMP_TO_INDEX = "JUMP_TO_INDEX"
    const val SET_SHUFFLE = "SET_SHUFFLE"
    const val SET_REPEAT = "SET_REPEAT"
    const val SET_VOLUME = "SET_VOLUME"
}

data class MonaRemoteCommand(
    val id: String,
    val type: String,
    val fromDeviceId: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val positionMs: Long = 0L,
    val index: Int = 0,
    val shouldPlay: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = 0,
    val volume: Float = 1f,
    val queueItems: List<MonaQueueItemPayload> = emptyList(),
    val contextType: String = "PLAY_QUEUE",
    val contextName: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("fromDeviceId", fromDeviceId)
        put("createdAtMs", createdAtMs)
        put("positionMs", positionMs)
        put("index", index)
        put("shouldPlay", shouldPlay)
        put("shuffleEnabled", shuffleEnabled)
        put("repeatMode", repeatMode)
        put("volume", volume.coerceIn(0f, 1f).toDouble())
        put("contextType", contextType)
        put("contextName", contextName)
        if (queueItems.isNotEmpty()) {
            put("queueItems", JSONArray().apply {
                queueItems.forEach { put(it.toJson()) }
            })
        }
    }

    companion object {
        fun fromJson(obj: JSONObject?): MonaRemoteCommand? {
            if (obj == null) return null
            val type = obj.optString("type").trim().uppercase(Locale.US)
            if (type.isBlank()) return null
            val items = mutableListOf<MonaQueueItemPayload>()
            val arr = obj.optJSONArray("queueItems")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    MonaQueueItemPayload.fromJson(arr.optJSONObject(i))?.let(items::add)
                }
            }
            return MonaRemoteCommand(
                id = obj.optString("id").ifBlank { "${type}_${obj.optLong("createdAtMs", System.currentTimeMillis())}" },
                type = type,
                fromDeviceId = obj.optString("fromDeviceId"),
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                index = obj.optInt("index", 0),
                shouldPlay = obj.optBoolean("shouldPlay", false),
                shuffleEnabled = obj.optBoolean("shuffleEnabled", false),
                repeatMode = obj.optInt("repeatMode", 0).coerceIn(0, 2),
                volume = obj.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f),
                queueItems = items,
                contextType = obj.optString("contextType", "PLAY_QUEUE"),
                contextName = obj.optString("contextName", ""),
            )
        }
    }
}

data class MonaRemotePlaybackState(
    val deviceId: String = "",
    val deviceName: String = "",
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val driveFileId: String? = null,
    val artUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = 0,
    val volume: Float = 1f,
    val currentIndex: Int = -1,
    val queueItems: List<MonaQueueItemPayload> = emptyList(),
    val updatedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("deviceName", deviceName)
        put("trackId", trackId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        if (!driveFileId.isNullOrBlank()) put("driveFileId", driveFileId)
        if (!artUrl.isNullOrBlank()) put("artUrl", artUrl)
        put("positionMs", positionMs.coerceAtLeast(0L))
        put("durationMs", durationMs.coerceAtLeast(0L))
        put("isPlaying", isPlaying)
        put("isBuffering", isBuffering)
        put("shuffleEnabled", shuffleEnabled)
        put("repeatMode", repeatMode.coerceIn(0, 2))
        put("volume", volume.coerceIn(0f, 1f).toDouble())
        put("currentIndex", currentIndex)
        put("updatedAtMs", updatedAtMs)
        put("queueItems", JSONArray().apply {
            queueItems.take(80).forEach { put(it.toJson()) }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject?): MonaRemotePlaybackState? {
            if (obj == null) return null
            val items = mutableListOf<MonaQueueItemPayload>()
            val arr = obj.optJSONArray("queueItems")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    MonaQueueItemPayload.fromJson(arr.optJSONObject(i))?.let(items::add)
                }
            }
            val rawArt = obj.optString("artUrl").takeIf { it.isNotBlank() }
            val safeArt = rawArt?.takeIf { MonaConnectSecurity.isPrivateLanHttpUrl(it) }
            return MonaRemotePlaybackState(
                deviceId = obj.optString("deviceId"),
                deviceName = obj.optString("deviceName"),
                trackId = obj.optString("trackId"),
                title = obj.optString("title"),
                artist = obj.optString("artist"),
                album = obj.optString("album"),
                driveFileId = obj.optString("driveFileId").takeIf { it.isNotBlank() },
                artUrl = safeArt,
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                isPlaying = obj.optBoolean("isPlaying", false),
                isBuffering = obj.optBoolean("isBuffering", false),
                shuffleEnabled = obj.optBoolean("shuffleEnabled", false),
                repeatMode = obj.optInt("repeatMode", 0).coerceIn(0, 2),
                volume = obj.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f),
                currentIndex = obj.optInt("currentIndex", -1),
                queueItems = items,
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis()),
            )
        }
    }
}

data class MonaConnectConfig(
    val deviceId: String = "",
    val deviceName: String = defaultMonaDeviceName(),
    val enabled: Boolean = true,
    val firebaseUrl: String = DEFAULT_FIREBASE_RTDB_URL,
    val driveAccountEmail: String = "",
    val connectCode: String = "",
) {
    val validatedFirebaseUrl: String?
        get() = MonaConnectSecurity.validateFirebaseRtdbUrl(
            firebaseUrl.trim().ifBlank { DEFAULT_FIREBASE_RTDB_URL }
        )

    val resolvedRoomKey: String?
        get() {
            val digits = connectCode.filter(Char::isDigit)
            if (digits.length == 6) return "code_$digits"
            val email = driveAccountEmail.trim().lowercase(Locale.US)
            if (email.isNotBlank()) return MonaConnectSecurity.sha256Hex(email)
            return null
        }

    val roomModeLabel: String
        get() {
            val digits = connectCode.filter(Char::isDigit)
            if (digits.length == 6) return "Code $digits"
            if (driveAccountEmail.isNotBlank()) return "Google account"
            return "Local Wi-Fi only"
        }
}

data class MonaConnectUiState(
    val deviceId: String = "",
    val deviceName: String = defaultMonaDeviceName(),
    val isEnabled: Boolean = true,
    val isCloudConfigured: Boolean = false,
    val roomModeLabel: String = "Local Wi-Fi only",
    val discoveredPeers: List<MonaPeerDevice> = emptyList(),
    val connectedPeer: MonaPeerDevice? = null,
    val connectingPeerId: String? = null,
    val remoteVolume: Float = 1f,
    val isScanning: Boolean = false,
    val errorMessage: String? = null,
)

fun defaultMonaDeviceName(): String {
    val model = Build.MODEL?.trim().orEmpty()
    if (model.isNotBlank()) return model
    val device = Build.DEVICE?.trim().orEmpty()
    return device.ifBlank { "Mona Phone" }
}

object MonaConnectSecurity {
    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Strictly accepts only HTTPS Firebase Realtime Database hosts
     * (*.firebaseio.com or *.firebasedatabase.app) to prevent arbitrary outbound redirects.
     */
    fun validateFirebaseRtdbUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.US) ?: return null
        val allowedHost = host.endsWith(".firebaseio.com") || host.endsWith(".firebasedatabase.app")
        if (!allowedHost) return null
        if (!uri.userInfo.isNullOrBlank()) return null
        return "https://$host"
    }

    /**
     * Accepts only RFC1918 private LAN HTTP endpoints (10/8, 172.16/12, 192.168/16) with valid port
     * for local-only Wi-Fi media streaming and peer RPC, blocking loopback and link-local metadata IPs.
     */
    fun isPrivateLanHttpUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("http", ignoreCase = true)) return false
        val host = uri.host ?: return false
        val port = uri.port
        if (port !in 1..65535) return false
        return isPrivateLanIpv4(host)
    }

    fun isPrivateLanIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val bytes = parts.map { it.toIntOrNull() ?: return false }
        if (bytes.any { it !in 0..255 }) return false
        val b0 = bytes[0]
        val b1 = bytes[1]
        if (b0 == 127 || b0 == 0 || (b0 == 169 && b1 == 254)) return false
        return (b0 == 10) ||
            (b0 == 172 && b1 in 16..31) ||
            (b0 == 192 && b1 == 168)
    }

    fun isPrivateLanAddress(address: InetAddress?): Boolean {
        val ipv4 = address as? Inet4Address ?: return false
        return isPrivateLanIpv4(ipv4.hostAddress.orEmpty())
    }
}
