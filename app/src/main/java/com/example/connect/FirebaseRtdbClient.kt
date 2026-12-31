package com.example.connect

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Pure OkHttp + JSONObject Firebase Realtime Database REST & SSE client.
 * Requires zero Firebase SDK dependencies and zero google-services.json.
 */
class FirebaseRtdbClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val restClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Long-lived SSE stream
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    suspend fun putDevicePresence(
        baseUrl: String,
        roomKey: String,
        deviceId: String,
        peer: MonaPeerDevice,
    ): Boolean = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "rooms", roomKey, "devices", deviceId) ?: return@withContext false
        val bodyJson = JSONObject().apply {
            put("deviceId", peer.deviceId)
            put("name", peer.name)
            put("type", peer.type.name)
            put("lastSeen", peer.lastSeenMs)
            if (!peer.localHost.isNullOrBlank()) put("localHost", peer.localHost)
            put("localPort", peer.localPort)
            if (!peer.lanToken.isNullOrBlank()) put("lanToken", peer.lanToken)
            put("isPlaying", peer.isPlaying)
            put("currentTrackSummary", peer.currentTrackSummary)
        }
        executePut(url, bodyJson.toString())
    }

    suspend fun removeDevicePresence(
        baseUrl: String,
        roomKey: String,
        deviceId: String,
    ) = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "rooms", roomKey, "devices", deviceId) ?: return@withContext
        executeDelete(url)
    }

    suspend fun fetchRoomDevices(
        baseUrl: String,
        roomKey: String,
    ): List<MonaPeerDevice> = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "rooms", roomKey, "devices") ?: return@withContext emptyList()
        val raw = executeGet(url) ?: return@withContext emptyList()
        parseDevicesMap(raw)
    }

    suspend fun sendCommand(
        baseUrl: String,
        roomKey: String,
        targetDeviceId: String,
        command: MonaRemoteCommand,
    ): Boolean = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "rooms", roomKey, "commands", targetDeviceId) ?: return@withContext false
        executePost(url, command.toJson().toString())
    }

    suspend fun deleteCommand(
        baseUrl: String,
        roomKey: String,
        myDeviceId: String,
        commandKey: String,
    ) = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "rooms", roomKey, "commands", myDeviceId, commandKey) ?: return@withContext
        executeDelete(url)
    }

    suspend fun publishPlaybackState(
        baseUrl: String,
        roomKey: String,
        myDeviceId: String,
        state: MonaRemotePlaybackState,
    ): Boolean = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "rooms", roomKey, "state", myDeviceId) ?: return@withContext false
        executePut(url, state.toJson().toString())
    }

    suspend fun fetchPlaybackState(
        baseUrl: String,
        roomKey: String,
        targetDeviceId: String,
    ): MonaRemotePlaybackState? = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "rooms", roomKey, "state", targetDeviceId) ?: return@withContext null
        val raw = executeGet(url) ?: return@withContext null
        if (raw == "null") return@withContext null
        runCatching { MonaRemotePlaybackState.fromJson(JSONObject(raw)) }.getOrNull()
    }

    /**
     * Subscribes to Firebase RTDB Server-Sent Events on rooms/<roomKey>/commands/<myDeviceId>.json
     * with automatic exponential backoff reconnect.
     */
    fun observeCommands(
        baseUrl: String,
        roomKey: String,
        myDeviceId: String,
    ): Flow<Pair<String, MonaRemoteCommand>> = flow {
        val url = buildUrl(baseUrl, "rooms", roomKey, "commands", myDeviceId) ?: return@flow
        var backoffMs = 1_000L

        while (currentCoroutineContext().isActive) {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .build()

            val call = sseClient.newCall(request)
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        delay(backoffMs)
                        backoffMs = (backoffMs * 2L).coerceAtMost(15_000L)
                        return@use
                    }
                    backoffMs = 1_000L
                    val body = response.body ?: return@use
                    BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                        var currentEvent = ""
                        val dataBuilder = StringBuilder()
                        while (currentCoroutineContext().isActive) {
                            val line = reader.readLine() ?: break
                            when {
                                line.startsWith("event:") -> {
                                    currentEvent = line.substringAfter("event:").trim()
                                }
                                line.startsWith("data:") -> {
                                    if (dataBuilder.isNotEmpty()) dataBuilder.append('\n')
                                    dataBuilder.append(line.substringAfter("data:").trim())
                                }
                                line.isBlank() -> {
                                    val payloadText = dataBuilder.toString()
                                    dataBuilder.setLength(0)
                                    if ((currentEvent == "put" || currentEvent == "patch") && payloadText.isNotBlank()) {
                                        extractCommandsFromSsePayload(payloadText).forEach { emit(it) }
                                    } else if (currentEvent == "cancel" || currentEvent == "auth_revoked") {
                                        break
                                    }
                                    currentEvent = ""
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                call.cancel()
            }

            if (currentCoroutineContext().isActive) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(15_000L)
            }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Subscribes to Firebase RTDB Server-Sent Events on rooms/<roomKey>/state/<peerDeviceId>.json
     * and emits merged live MonaRemotePlaybackState snapshots.
     */
    fun observePeerState(
        baseUrl: String,
        roomKey: String,
        peerDeviceId: String,
    ): Flow<MonaRemotePlaybackState> = flow {
        val url = buildUrl(baseUrl, "rooms", roomKey, "state", peerDeviceId) ?: return@flow
        var backoffMs = 1_000L
        var currentStateJson = JSONObject()

        while (currentCoroutineContext().isActive) {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .build()

            val call = sseClient.newCall(request)
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        delay(backoffMs)
                        backoffMs = (backoffMs * 2L).coerceAtMost(15_000L)
                        return@use
                    }
                    backoffMs = 1_000L
                    val body = response.body ?: return@use
                    BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                        var currentEvent = ""
                        val dataBuilder = StringBuilder()
                        while (currentCoroutineContext().isActive) {
                            val line = reader.readLine() ?: break
                            when {
                                line.startsWith("event:") -> {
                                    currentEvent = line.substringAfter("event:").trim()
                                }
                                line.startsWith("data:") -> {
                                    if (dataBuilder.isNotEmpty()) dataBuilder.append('\n')
                                    dataBuilder.append(line.substringAfter("data:").trim())
                                }
                                line.isBlank() -> {
                                    val payloadText = dataBuilder.toString()
                                    dataBuilder.setLength(0)
                                    if ((currentEvent == "put" || currentEvent == "patch") && payloadText.isNotBlank()) {
                                        val updated = applyStateSseUpdate(currentStateJson, currentEvent, payloadText)
                                        if (updated != null) {
                                            currentStateJson = updated
                                            MonaRemotePlaybackState.fromJson(currentStateJson)?.let { emit(it) }
                                        }
                                    } else if (currentEvent == "cancel" || currentEvent == "auth_revoked") {
                                        break
                                    }
                                    currentEvent = ""
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                call.cancel()
            }

            if (currentCoroutineContext().isActive) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(15_000L)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun extractCommandsFromSsePayload(payloadText: String): List<Pair<String, MonaRemoteCommand>> {
        val result = mutableListOf<Pair<String, MonaRemoteCommand>>()
        val envelope = runCatching { JSONObject(payloadText) }.getOrNull() ?: return result
        val path = envelope.optString("path", "/")
        val dataObj = envelope.opt("data")
        if (dataObj == null || dataObj == JSONObject.NULL) return result

        if (path == "/" && dataObj is JSONObject) {
            val keys = dataObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val cmdObj = dataObj.optJSONObject(key)
                MonaRemoteCommand.fromJson(cmdObj)?.let { result.add(key to it) }
            }
        } else if (path.startsWith("/") && dataObj is JSONObject) {
            val key = path.trimStart('/').substringBefore('/')
            if (key.isNotBlank()) {
                MonaRemoteCommand.fromJson(dataObj)?.let { result.add(key to it) }
            }
        }
        return result.sortedBy { it.second.createdAtMs }
    }

    private fun applyStateSseUpdate(
        current: JSONObject,
        eventType: String,
        payloadText: String,
    ): JSONObject? {
        val envelope = runCatching { JSONObject(payloadText) }.getOrNull() ?: return null
        val path = envelope.optString("path", "/")
        val data = envelope.opt("data")
        if (data == null || data == JSONObject.NULL) return null

        val next = JSONObject(current.toString())
        if (path == "/" && data is JSONObject) {
            if (eventType == "put") {
                return data
            }
            val keys = data.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                next.put(k, data.get(k))
            }
            return next
        } else if (path.startsWith("/")) {
            val key = path.trimStart('/').substringBefore('/')
            if (key.isNotBlank()) {
                next.put(key, data)
                return next
            }
        }
        return null
    }

    private fun parseDevicesMap(rawJson: String): List<MonaPeerDevice> {
        if (rawJson.isBlank() || rawJson == "null") return emptyList()
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val list = mutableListOf<MonaPeerDevice>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = root.optJSONObject(key) ?: continue
            val deviceId = obj.optString("deviceId").ifBlank { key }
            val name = obj.optString("name").ifBlank { "Mona Device" }
            val host = obj.optString("localHost").takeIf { it.isNotBlank() && MonaConnectSecurity.isPrivateLanIpv4(it) }
            val port = obj.optInt("localPort", 0).takeIf { it in 1..65535 } ?: 0
            list.add(
                MonaPeerDevice(
                    deviceId = deviceId,
                    name = name,
                    type = MonaDeviceFormFactor.fromWire(obj.optString("type")),
                    lastSeenMs = obj.optLong("lastSeen", 0L),
                    localHost = host,
                    localPort = port,
                    lanToken = obj.optString("lanToken").takeIf { it.isNotBlank() },
                    isPlaying = obj.optBoolean("isPlaying", false),
                    currentTrackSummary = obj.optString("currentTrackSummary"),
                    isOnlineCloud = true,
                    isSameWifi = false,
                )
            )
        }
        return list
    }

    private fun buildUrl(baseUrl: String, vararg segments: String): String? {
        val safeBase = MonaConnectSecurity.validateFirebaseRtdbUrl(baseUrl) ?: return null
        val encodedPath = segments.joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
        return "$safeBase/$encodedPath.json"
    }

    private fun executeGet(url: String): String? = runCatching {
        val req = Request.Builder().url(url).get().build()
        restClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string()
        }
    }.getOrNull()

    private fun executePut(url: String, jsonBody: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .put(jsonBody.toRequestBody(jsonMediaType))
            .build()
        restClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun executePost(url: String, jsonBody: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(jsonMediaType))
            .build()
        restClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun executeDelete(url: String): Boolean = runCatching {
        val req = Request.Builder().url(url).delete().build()
        restClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)
}
