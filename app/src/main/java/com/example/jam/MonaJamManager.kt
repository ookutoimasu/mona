package com.example.jam

import com.example.connect.DEFAULT_FIREBASE_RTDB_URL
import com.example.connect.MonaConnectSecurity
import com.example.data.db.TrackEntity
import com.example.playback.PlaybackUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Manages Mona Jam real-time collaborative sessions over Firebase Realtime Database
 * under `/rooms/monajam_<6digits>` (14-char room key satisfying RTDB `$roomKey.length >= 11`).
 */
class MonaJamManager(
    private val getFirebaseBaseUrl: () -> String,
    private val ensureDriveFileShared: suspend (driveFileId: String) -> Unit,
    private val onHostCommandReceived: (MonaJamCommand) -> Unit,
    private val onGuestStateUpdated: (MonaJamUiState) -> Unit,
    private val onSessionMessage: (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private val _uiState = MutableStateFlow(MonaJamUiState())
    val uiState: StateFlow<MonaJamUiState> = _uiState.asStateFlow()

    private var syncLoopJob: Job? = null
    private var localDeviceId: String = ""
    private var localDeviceName: String = "Mona"
    private val sharedDriveIds = ConcurrentHashMap.newKeySet<String>()
    private val processedCommandIds = ConcurrentHashMap.newKeySet<String>()

    private fun resolveRtdbBaseUrl(): String? {
        val raw = getFirebaseBaseUrl().trim().ifBlank { DEFAULT_FIREBASE_RTDB_URL }
        return MonaConnectSecurity.validateFirebaseRtdbUrl(raw)
    }

    fun setPendingJoinCode(code: String?) {
        _uiState.update { it.copy(pendingJoinCode = code, errorMessage = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    /**
     * Host starts a new Mona Jam session under `/rooms/monajam_<6digits>`.
     */
    fun startJam(
        hostName: String,
        deviceId: String,
        playbackState: PlaybackUiState,
        allowGuestControl: Boolean = true,
    ) {
        val baseUrl = resolveRtdbBaseUrl()
        if (baseUrl == null) {
            _uiState.update { it.copy(errorMessage = "Cloud backend URL is unavailable.") }
            return
        }

        stopLoopsOnly()
        localDeviceId = deviceId
        localDeviceName = hostName.ifBlank { "Mona Host" }
        processedCommandIds.clear()

        _uiState.update { it.copy(isBusy = true, errorMessage = null) }

        scope.launch {
            val code = generateUniqueCode(baseUrl)
            if (code == null) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Couldn't create Jam session. Try again.") }
                return@launch
            }
            val roomKey = MonaJamProtocol.buildJamRoomKey(code)
            val now = System.currentTimeMillis()
            val hostParticipant = MonaJamParticipant(
                deviceId = deviceId,
                name = localDeviceName,
                isHost = true,
                mode = MonaJamGuestMode.LISTEN_ON_DEVICE,
                lastSeenMs = now,
            )
            val jamPlayback = playbackState.toJamPlayback(now)
            val jamQueue = playbackState.queue.take(50).map { it.toJamTrackItem() }

            val roomDoc = JSONObject().apply {
                put("code", code)
                put("active", true)
                put("hostDeviceId", deviceId)
                put("hostName", localDeviceName)
                put("allowGuestControl", allowGuestControl)
                put("createdAt", now)
                put("updatedAt", now)
                put("playback", jamPlayback.toJson())
                put("queue", JSONArray().apply { jamQueue.forEach { put(it.toJson()) } })
                put(
                    "participants",
                    JSONObject().apply {
                        put(deviceId, hostParticipant.toJson())
                    },
                )
            }

            val created = httpPutJson("$baseUrl/rooms/$roomKey.json", roomDoc.toString())
            if (!created) {
                _uiState.update {
                    it.copy(isBusy = false, errorMessage = "Could not connect to Mona Jam server.")
                }
                return@launch
            }

            // Ensure active & upcoming Drive tracks are streamable by guests
            ensureDriveTracksSharedAsync(playbackState.currentTrack, playbackState.queue.take(10))

            _uiState.value = MonaJamUiState(
                role = MonaJamRole.HOST,
                code = code,
                hostDeviceId = deviceId,
                hostName = localDeviceName,
                allowGuestControl = allowGuestControl,
                guestMode = MonaJamGuestMode.LISTEN_ON_DEVICE,
                participants = listOf(hostParticipant),
                playback = jamPlayback,
                queue = jamQueue,
                isBusy = false,
            )
            onSessionMessage("Jam started · Code ${MonaJamProtocol.formatCodeForDisplay(code)}")
            startHostPollingLoop(baseUrl, roomKey)
        }
    }

    /**
     * Publishes host's latest playback state & queue to the active Jam room.
     */
    fun publishHostPlayback(playbackState: PlaybackUiState) {
        val current = _uiState.value
        if (current.role != MonaJamRole.HOST || current.code.isBlank()) return
        val baseUrl = resolveRtdbBaseUrl() ?: return
        val roomKey = MonaJamProtocol.buildJamRoomKey(current.code)
        val now = System.currentTimeMillis()
        val jamPlayback = playbackState.toJamPlayback(now)
        val jamQueue = playbackState.queue.take(50).map { it.toJamTrackItem() }

        _uiState.update { it.copy(playback = jamPlayback, queue = jamQueue) }
        ensureDriveTracksSharedAsync(playbackState.currentTrack, playbackState.queue.take(8))

        scope.launch {
            val patch = JSONObject().apply {
                put("playback", jamPlayback.toJson())
                put("queue", JSONArray().apply { jamQueue.forEach { put(it.toJson()) } })
                put("updatedAt", now)
            }
            httpPatchJson("$baseUrl/rooms/$roomKey.json", patch.toString())
        }
    }

    fun setAllowGuestControl(allow: Boolean) {
        val current = _uiState.value
        if (current.role != MonaJamRole.HOST || current.code.isBlank()) return
        val baseUrl = resolveRtdbBaseUrl() ?: return
        val roomKey = MonaJamProtocol.buildJamRoomKey(current.code)

        _uiState.update { it.copy(allowGuestControl = allow) }
        scope.launch {
            val patch = JSONObject().apply {
                put("allowGuestControl", allow)
                put("updatedAt", System.currentTimeMillis())
            }
            httpPatchJson("$baseUrl/rooms/$roomKey.json", patch.toString())
        }
    }

    /**
     * Guest joins an existing Mona Jam session by 6-digit code or `mona://jam?code=...` link.
     */
    fun joinJam(
        rawCodeOrLink: String,
        guestName: String,
        deviceId: String,
        mode: MonaJamGuestMode,
        onJoined: () -> Unit = {},
    ) {
        val code = MonaJamProtocol.parseJamCodeFromInput(rawCodeOrLink)
        if (code == null || !MonaJamProtocol.isValidJamCode(code)) {
            _uiState.update { it.copy(errorMessage = "Enter a valid 6-digit Jam code.") }
            return
        }
        val baseUrl = resolveRtdbBaseUrl()
        if (baseUrl == null) {
            _uiState.update { it.copy(errorMessage = "Cloud backend URL is unavailable.") }
            return
        }

        stopLoopsOnly()
        localDeviceId = deviceId
        localDeviceName = guestName.ifBlank { "Mona Guest" }
        _uiState.update { it.copy(isBusy = true, errorMessage = null) }

        scope.launch {
            val roomKey = MonaJamProtocol.buildJamRoomKey(code)
            val rawRoom = httpGetString("$baseUrl/rooms/$roomKey.json")
            val roomJson = rawRoom?.takeIf { it.isNotBlank() && it != "null" }
                ?.let { runCatching { JSONObject(it) }.getOrNull() }

            if (roomJson == null) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Jam session not found.") }
                return@launch
            }

            val isActiveFlag = roomJson.optBoolean("active", true)
            val updatedAt = roomJson.optLong("updatedAt", 0L)
            if (!isActiveFlag || MonaJamProtocol.isSessionExpired(updatedAt)) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Jam session has ended") }
                return@launch
            }

            val now = System.currentTimeMillis()
            val participant = MonaJamParticipant(
                deviceId = deviceId,
                name = localDeviceName,
                isHost = false,
                mode = mode,
                lastSeenMs = now,
            )
            val joinedOk = httpPutJson(
                "$baseUrl/rooms/$roomKey/participants/$deviceId.json",
                participant.toJson().toString(),
            )
            if (!joinedOk) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Couldn't join Jam session.") }
                return@launch
            }

            val parsedState = parseRoomSnapshot(
                roomJson = roomJson,
                role = MonaJamRole.GUEST,
                code = code,
                guestMode = mode,
                ensureSelf = participant,
            )
            _uiState.value = parsedState
            withContext(Dispatchers.Main) {
                onGuestStateUpdated(parsedState)
                onJoined()
            }
            onSessionMessage("Joined ${parsedState.hostName}'s Jam")
            startGuestPollingLoop(baseUrl, roomKey)
        }
    }

    fun setGuestMode(mode: MonaJamGuestMode) {
        val current = _uiState.value
        if (current.role != MonaJamRole.GUEST || current.code.isBlank()) return
        val baseUrl = resolveRtdbBaseUrl() ?: return
        val roomKey = MonaJamProtocol.buildJamRoomKey(current.code)

        val updated = current.copy(guestMode = mode)
        _uiState.value = updated
        onGuestStateUpdated(updated)

        scope.launch {
            val participant = MonaJamParticipant(
                deviceId = localDeviceId,
                name = localDeviceName,
                isHost = false,
                mode = mode,
                lastSeenMs = System.currentTimeMillis(),
            )
            httpPutJson("$baseUrl/rooms/$roomKey/participants/$localDeviceId.json", participant.toJson().toString())
        }
    }

    fun sendGuestCommand(
        type: String,
        positionMs: Long = 0L,
        track: TrackEntity? = null,
    ) {
        val current = _uiState.value
        if (current.role != MonaJamRole.GUEST || current.code.isBlank()) return
        if (type != MonaJamCommandType.ADD_TO_QUEUE && !current.allowGuestControl) {
            onSessionMessage("Host disabled guest playback controls")
            return
        }
        val baseUrl = resolveRtdbBaseUrl() ?: return
        val roomKey = MonaJamProtocol.buildJamRoomKey(current.code)
        val cmdId = "cmd_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val cmd = MonaJamCommand(
            id = cmdId,
            type = type,
            fromDeviceId = localDeviceId,
            positionMs = positionMs,
            track = track?.toJamTrackItem(),
        )
        scope.launch {
            if (track?.driveFileId != null) {
                ensureDriveTracksSharedAsync(track, emptyList())
            }
            httpPutJson("$baseUrl/rooms/$roomKey/commands/$cmdId.json", cmd.toJson().toString())
        }
    }

    fun endJam() {
        val current = _uiState.value
        val code = current.code
        stopLoopsOnly()
        _uiState.value = MonaJamUiState()
        if (current.role == MonaJamRole.HOST && code.isNotBlank()) {
            val baseUrl = resolveRtdbBaseUrl()
            if (baseUrl != null) {
                val roomKey = MonaJamProtocol.buildJamRoomKey(code)
                scope.launch {
                    val patch = JSONObject().apply {
                        put("active", false)
                        put("updatedAt", System.currentTimeMillis())
                    }
                    httpPatchJson("$baseUrl/rooms/$roomKey.json", patch.toString())
                    delay(1_500L)
                    httpDelete("$baseUrl/rooms/$roomKey.json")
                }
            }
        }
        onSessionMessage("Jam session ended")
    }

    fun leaveJam() {
        val current = _uiState.value
        val code = current.code
        val devId = localDeviceId
        stopLoopsOnly()
        _uiState.value = MonaJamUiState()
        if (current.role == MonaJamRole.GUEST && code.isNotBlank() && devId.isNotBlank()) {
            val baseUrl = resolveRtdbBaseUrl()
            if (baseUrl != null) {
                val roomKey = MonaJamProtocol.buildJamRoomKey(code)
                scope.launch {
                    httpDelete("$baseUrl/rooms/$roomKey/participants/$devId.json")
                }
            }
        }
        onSessionMessage("Left Jam session")
    }

    private fun startHostPollingLoop(baseUrl: String, roomKey: String) {
        syncLoopJob = scope.launch {
            var lastHeartbeatAt = 0L
            while (isActive && _uiState.value.role == MonaJamRole.HOST) {
                val now = System.currentTimeMillis()
                if (now - lastHeartbeatAt >= 12_000L) {
                    lastHeartbeatAt = now
                    val hostParticipant = MonaJamParticipant(
                        deviceId = localDeviceId,
                        name = localDeviceName,
                        isHost = true,
                        mode = MonaJamGuestMode.LISTEN_ON_DEVICE,
                        lastSeenMs = now,
                    )
                    httpPutJson(
                        "$baseUrl/rooms/$roomKey/participants/$localDeviceId.json",
                        hostParticipant.toJson().toString(),
                    )
                }

                val rawParticipants = httpGetString("$baseUrl/rooms/$roomKey/participants.json")
                if (!rawParticipants.isNullOrBlank() && rawParticipants != "null") {
                    val pObj = runCatching { JSONObject(rawParticipants) }.getOrNull()
                    if (pObj != null) {
                        val activeList = parseParticipants(pObj, now)
                        _uiState.update { it.copy(participants = activeList) }
                    }
                }

                val rawCommands = httpGetString("$baseUrl/rooms/$roomKey/commands.json")
                if (!rawCommands.isNullOrBlank() && rawCommands != "null") {
                    val cmdObj = runCatching { JSONObject(rawCommands) }.getOrNull()
                    if (cmdObj != null) {
                        val keys = cmdObj.keys()
                        val pending = mutableListOf<MonaJamCommand>()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            if (processedCommandIds.add(k)) {
                                MonaJamCommand.fromJson(k, cmdObj.optJSONObject(k))?.let { pending.add(it) }
                            }
                            httpDelete("$baseUrl/rooms/$roomKey/commands/$k.json")
                        }
                        if (pending.isNotEmpty()) {
                            val allowControl = _uiState.value.allowGuestControl
                            val sorted = pending.sortedBy { it.createdAtMs }
                            withContext(Dispatchers.Main) {
                                sorted.forEach { cmd ->
                                    if (cmd.type == MonaJamCommandType.ADD_TO_QUEUE || allowControl) {
                                        onHostCommandReceived(cmd)
                                    }
                                }
                            }
                        }
                    }
                }

                delay(1_200L)
            }
        }
    }

    private fun startGuestPollingLoop(baseUrl: String, roomKey: String) {
        syncLoopJob = scope.launch {
            var lastHeartbeatAt = 0L
            while (isActive && _uiState.value.role == MonaJamRole.GUEST) {
                val now = System.currentTimeMillis()
                if (now - lastHeartbeatAt >= 12_000L) {
                    lastHeartbeatAt = now
                    val selfParticipant = MonaJamParticipant(
                        deviceId = localDeviceId,
                        name = localDeviceName,
                        isHost = false,
                        mode = _uiState.value.guestMode,
                        lastSeenMs = now,
                    )
                    httpPutJson(
                        "$baseUrl/rooms/$roomKey/participants/$localDeviceId.json",
                        selfParticipant.toJson().toString(),
                    )
                }

                val rawRoom = httpGetString("$baseUrl/rooms/$roomKey.json")
                val roomJson = rawRoom?.takeIf { it.isNotBlank() && it != "null" }
                    ?.let { runCatching { JSONObject(it) }.getOrNull() }

                if (roomJson == null ||
                    !roomJson.optBoolean("active", true) ||
                    MonaJamProtocol.isSessionExpired(roomJson.optLong("updatedAt", 0L), now)
                ) {
                    _uiState.value = MonaJamUiState(errorMessage = "Jam session has ended")
                    withContext(Dispatchers.Main) {
                        onSessionMessage("Jam session has ended")
                        onGuestStateUpdated(_uiState.value)
                    }
                    break
                }

                val current = _uiState.value
                val updatedState = parseRoomSnapshot(
                    roomJson = roomJson,
                    role = MonaJamRole.GUEST,
                    code = current.code,
                    guestMode = current.guestMode,
                    ensureSelf = null,
                )
                _uiState.value = updatedState
                withContext(Dispatchers.Main) {
                    onGuestStateUpdated(updatedState)
                }

                delay(1_200L)
            }
        }
    }

    private fun parseRoomSnapshot(
        roomJson: JSONObject,
        role: MonaJamRole,
        code: String,
        guestMode: MonaJamGuestMode,
        ensureSelf: MonaJamParticipant?,
    ): MonaJamUiState {
        val now = System.currentTimeMillis()
        val participants = parseParticipants(roomJson.optJSONObject("participants"), now).toMutableList()
        if (ensureSelf != null && participants.none { it.deviceId == ensureSelf.deviceId }) {
            participants.add(ensureSelf)
        }
        return MonaJamUiState(
            role = role,
            code = code,
            hostDeviceId = roomJson.optString("hostDeviceId", ""),
            hostName = roomJson.optString("hostName", "").ifBlank { "Host" },
            allowGuestControl = roomJson.optBoolean("allowGuestControl", true),
            guestMode = guestMode,
            participants = participants,
            playback = MonaJamPlaybackState.fromJson(roomJson.optJSONObject("playback")),
            queue = MonaJamProtocol.parseQueueArray(roomJson.optJSONArray("queue")),
            isBusy = false,
            errorMessage = null,
        )
    }

    private fun parseParticipants(obj: JSONObject?, nowMs: Long): List<MonaJamParticipant> {
        if (obj == null) return emptyList()
        val list = mutableListOf<MonaJamParticipant>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val item = MonaJamParticipant.fromJson(k, obj.optJSONObject(k)) ?: continue
            if (item.isHost || item.lastSeenMs == 0L || (nowMs - item.lastSeenMs) <= MonaJamProtocol.PARTICIPANT_STALE_MS) {
                list.add(item)
            }
        }
        return list.sortedWith(compareByDescending<MonaJamParticipant> { it.isHost }.thenBy { it.name.lowercase() })
    }

    private fun ensureDriveTracksSharedAsync(current: TrackEntity?, upcoming: List<TrackEntity>) {
        val ids = buildSet {
            current?.driveFileId?.takeIf { it.isNotBlank() }?.let { add(it) }
            upcoming.forEach { t -> t.driveFileId?.takeIf { it.isNotBlank() }?.let { add(it) } }
        }
        ids.forEach { fileId ->
            if (sharedDriveIds.add(fileId)) {
                scope.launch {
                    runCatching { ensureDriveFileShared(fileId) }
                }
            }
        }
    }

    private fun generateUniqueCode(baseUrl: String): String? {
        repeat(6) {
            val candidate = Random.nextInt(100_000, 1_000_000).toString()
            val roomKey = MonaJamProtocol.buildJamRoomKey(candidate)
            val existing = httpGetString("$baseUrl/rooms/$roomKey/active.json")
            if (existing == null || existing == "null" || existing == "false") {
                return candidate
            }
        }
        return Random.nextInt(100_000, 1_000_000).toString()
    }

    private fun httpGetString(url: String): String? = runCatching {
        val req = Request.Builder().url(url).get().build()
        okHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }.getOrNull()

    private fun httpPutJson(url: String, json: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .put(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttp.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun httpPatchJson(url: String, json: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .patch(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttp.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun httpDelete(url: String): Boolean = runCatching {
        val req = Request.Builder().url(url).delete().build()
        okHttp.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun stopLoopsOnly() {
        syncLoopJob?.cancel()
        syncLoopJob = null
    }

    fun release() {
        stopLoopsOnly()
        scope.cancel()
    }

    private fun PlaybackUiState.toJamPlayback(nowMs: Long): MonaJamPlaybackState {
        val track = currentTrack
        return MonaJamPlaybackState(
            trackId = track?.id.orEmpty(),
            title = track?.title.orEmpty(),
            artist = track?.artist.orEmpty(),
            album = track?.album.orEmpty(),
            durationMs = durationMs.takeIf { it > 0L } ?: (track?.durationMs ?: 0L),
            driveFileId = track?.driveFileId,
            isPlaying = isPlaying,
            positionMs = positionMs,
            updatedAtMs = nowMs,
        )
    }

    private fun TrackEntity.toJamTrackItem(): MonaJamTrackItem = MonaJamTrackItem(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        driveFileId = driveFileId,
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
