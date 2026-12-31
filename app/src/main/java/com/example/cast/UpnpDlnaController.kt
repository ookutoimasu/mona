package com.example.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import com.example.data.db.TrackEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Pure-Kotlin UPnP / DLNA MediaRenderer controller (SSDP discovery + AVTransport & RenderingControl SOAP).
 * Built specifically for Samsung Crystal UHD / Tizen, LG webOS, and standard DLNA speakers/TVs.
 */
class UpnpDlnaController(
    private val context: Context,
    private val onStatusUpdate: (RemotePlaybackStatus) -> Unit,
    private val onTrackEnded: () -> Unit,
    private val onConnectionLost: (String) -> Unit,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val discoveredMap = ConcurrentHashMap<String, CastDevice>()
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var multicastLock: WifiManager.MulticastLock? = null
    private var scanJob: Job? = null
    private var pollJob: Job? = null

    @Volatile
    private var activeDevice: CastDevice? = null

    @Volatile
    private var hasObservedPlayingForCurrentTrack = false

    @Volatile
    private var trackEndDispatched = false

    @Volatile
    private var pendingSeekMs: Long = 0L

    @Volatile
    private var currentTrackDurationMs: Long = 0L

    @Volatile
    private var lastKnownVolume: Float = 0.5f

    @Volatile
    private var lastKnownPositionMs: Long = 0L

    @Volatile
    private var lastKnownPlaying: Boolean = false

    fun startDiscovery() {
        stopDiscovery()
        _isScanning.value = true
        scanJob = scope.launch {
            acquireMulticastLock()
            try {
                performSsdpSearch()
            } finally {
                releaseMulticastLock()
                _isScanning.value = false
            }
        }
    }

    fun stopDiscovery() {
        scanJob?.cancel()
        scanJob = null
        releaseMulticastLock()
        _isScanning.value = false
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("mona_ssdp_multicast")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }

    private suspend fun performSsdpSearch() = withContext(Dispatchers.IO) {
        val searchTargets = listOf(
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "urn:schemas-upnp-org:service:AVTransport:1",
        )
        val seenLocations = ConcurrentHashMap.newKeySet<String>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                soTimeout = 700
                reuseAddress = true
            }
            val group = InetAddress.getByName("239.255.255.250")

            // Send two bursts for reliable UDP discovery across home Wi-Fi routers
            repeat(2) { burst ->
                if (!isActive) return@withContext
                for (st in searchTargets) {
                    val mSearch = buildString {
                        append("M-SEARCH * HTTP/1.1\r\n")
                        append("HOST: 239.255.255.250:1900\r\n")
                        append("MAN: \"ssdp:discover\"\r\n")
                        append("MX: 2\r\n")
                        append("ST: $st\r\n")
                        append("USER-AGENT: Mona/1.0 UPnP/1.1 Android\r\n\r\n")
                    }.toByteArray(Charsets.UTF_8)
                    runCatching {
                        socket.send(DatagramPacket(mSearch, mSearch.size, group, 1900))
                    }
                }

                val deadline = System.currentTimeMillis() + if (burst == 0) 2_200L else 1_800L
                val buf = ByteArray(4096)
                while (isActive && System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                        val response = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val location = extractHeader(response, "LOCATION")
                        if (!location.isNullOrBlank() && seenLocations.add(location)) {
                            launch {
                                fetchAndRegisterDevice(location)
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Continue waiting until burst deadline
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun fetchAndRegisterDevice(locationUrl: String) {
        runCatching {
            val req = Request.Builder()
                .url(locationUrl)
                .header("User-Agent", "Mona/1.0 (Android)")
                .build()
            val xmlBody = okHttp.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            } ?: return

            val parsed = parseDeviceDescriptionXml(locationUrl, xmlBody) ?: return
            discoveredMap[parsed.id] = parsed
            _devices.value = discoveredMap.values.sortedBy { it.name.lowercase(Locale.US) }
        }
    }

    suspend fun loadAndPlay(
        device: CastDevice,
        track: TrackEntity,
        audioUrl: String,
        artUrl: String?,
        mimeType: String,
        positionMs: Long,
        autoPlay: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            pollJob?.cancel()
            pollJob = null

            val avUrl = device.avTransportControlUrl
                ?: return@withContext Result.failure(IllegalStateException("Missing AVTransport endpoint"))

            activeDevice = device
            hasObservedPlayingForCurrentTrack = false
            trackEndDispatched = false
            currentTrackDurationMs = track.durationMs
            lastKnownPositionMs = positionMs.coerceAtLeast(0L)
            pendingSeekMs = positionMs.coerceAtLeast(0L)
            lastKnownPlaying = autoPlay

            // Stop previous media cleanly (Samsung Tizen handles SetAVTransportURI best after Stop)
            sendSoapAction(
                controlUrl = avUrl,
                serviceType = SERVICE_AV_TRANSPORT,
                action = "Stop",
                bodyXml = "<InstanceID>0</InstanceID>",
            )

            val didl = buildDidlLiteMetadata(track, audioUrl, artUrl, mimeType)
            val setUriBody = buildString {
                append("<InstanceID>0</InstanceID>")
                append("<CurrentURI>${escapeXml(audioUrl)}</CurrentURI>")
                append("<CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>")
            }

            val setUriResult = sendSoapAction(
                controlUrl = avUrl,
                serviceType = SERVICE_AV_TRANSPORT,
                action = "SetAVTransportURI",
                bodyXml = setUriBody,
            )
            if (setUriResult.isFailure) {
                return@withContext Result.failure(
                    setUriResult.exceptionOrNull() ?: IllegalStateException("TV rejected track URI"),
                )
            }

            // Fetch initial TV volume if RenderingControl is available
            device.renderingControlUrl?.let { rcUrl ->
                fetchVolumeInternal(rcUrl)?.let { vol -> lastKnownVolume = vol }
            }

            if (autoPlay) {
                val playResult = sendSoapAction(
                    controlUrl = avUrl,
                    serviceType = SERVICE_AV_TRANSPORT,
                    action = "Play",
                    bodyXml = "<InstanceID>0</InstanceID><Speed>1</Speed>",
                )
                if (playResult.isFailure) {
                    return@withContext Result.failure(
                        playResult.exceptionOrNull() ?: IllegalStateException("TV failed to start playback"),
                    )
                }
                if (positionMs > 1_000L) {
                    delay(450L)
                    seekInternal(avUrl, positionMs)
                    pendingSeekMs = 0L
                }
            }

            runCatching {
                onStatusUpdate(
                    RemotePlaybackStatus(
                        isPlaying = autoPlay,
                        isBuffering = autoPlay,
                        positionMs = lastKnownPositionMs,
                        durationMs = currentTrackDurationMs,
                        volume = lastKnownVolume,
                    ),
                )
            }

            startStatusPolling(device)
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun play(): Boolean = withContext(Dispatchers.IO) {
        val avUrl = activeDevice?.avTransportControlUrl ?: return@withContext false
        val ok = sendSoapAction(
            controlUrl = avUrl,
            serviceType = SERVICE_AV_TRANSPORT,
            action = "Play",
            bodyXml = "<InstanceID>0</InstanceID><Speed>1</Speed>",
        ).isSuccess
        if (ok) {
            lastKnownPlaying = true
            if (pendingSeekMs > 1_000L) {
                val target = pendingSeekMs
                pendingSeekMs = 0L
                delay(400L)
                seekInternal(avUrl, target)
            }
            onStatusUpdate(
                RemotePlaybackStatus(
                    isPlaying = true,
                    isBuffering = false,
                    positionMs = lastKnownPositionMs,
                    durationMs = currentTrackDurationMs,
                    volume = lastKnownVolume,
                ),
            )
        }
        ok
    }

    suspend fun pause(): Boolean = withContext(Dispatchers.IO) {
        val avUrl = activeDevice?.avTransportControlUrl ?: return@withContext false
        val ok = sendSoapAction(
            controlUrl = avUrl,
            serviceType = SERVICE_AV_TRANSPORT,
            action = "Pause",
            bodyXml = "<InstanceID>0</InstanceID>",
        ).isSuccess
        if (ok) {
            lastKnownPlaying = false
            onStatusUpdate(
                RemotePlaybackStatus(
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = lastKnownPositionMs,
                    durationMs = currentTrackDurationMs,
                    volume = lastKnownVolume,
                ),
            )
        }
        ok
    }

    suspend fun seekTo(positionMs: Long): Boolean = withContext(Dispatchers.IO) {
        val avUrl = activeDevice?.avTransportControlUrl ?: return@withContext false
        val clamped = positionMs.coerceAtLeast(0L)
        lastKnownPositionMs = clamped
        if (!lastKnownPlaying && !hasObservedPlayingForCurrentTrack) {
            pendingSeekMs = clamped
            return@withContext true
        }
        seekInternal(avUrl, clamped)
    }

    suspend fun setVolume(volume01: Float): Boolean = withContext(Dispatchers.IO) {
        val rcUrl = activeDevice?.renderingControlUrl ?: return@withContext false
        val clamped = volume01.coerceIn(0f, 1f)
        val percent = (clamped * 100f).toInt().coerceIn(0, 100)
        val ok = sendSoapAction(
            controlUrl = rcUrl,
            serviceType = SERVICE_RENDERING_CONTROL,
            action = "SetVolume",
            bodyXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$percent</DesiredVolume>",
        ).isSuccess
        if (ok) {
            lastKnownVolume = clamped
        }
        ok
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        pollJob?.cancel()
        pollJob = null
        val avUrl = activeDevice?.avTransportControlUrl
        activeDevice = null
        hasObservedPlayingForCurrentTrack = false
        trackEndDispatched = false
        pendingSeekMs = 0L
        if (avUrl != null) {
            sendSoapAction(
                controlUrl = avUrl,
                serviceType = SERVICE_AV_TRANSPORT,
                action = "Stop",
                bodyXml = "<InstanceID>0</InstanceID>",
            )
        }
    }

    private fun startStatusPolling(device: CastDevice) {
        pollJob?.cancel()
        pollJob = scope.launch {
            var consecutiveErrors = 0
            while (isActive && activeDevice?.id == device.id) {
                delay(1_000L)
                try {
                    val avUrl = device.avTransportControlUrl ?: break
                    val transportResp = sendSoapAction(
                        controlUrl = avUrl,
                        serviceType = SERVICE_AV_TRANSPORT,
                        action = "GetTransportInfo",
                        bodyXml = "<InstanceID>0</InstanceID>",
                    )
                    val posResp = sendSoapAction(
                        controlUrl = avUrl,
                        serviceType = SERVICE_AV_TRANSPORT,
                        action = "GetPositionInfo",
                        bodyXml = "<InstanceID>0</InstanceID>",
                    )

                    if (transportResp.isFailure && posResp.isFailure) {
                        consecutiveErrors++
                        if (consecutiveErrors >= 5) {
                            activeDevice = null
                            runCatching { onConnectionLost("Lost connection to ${device.name}") }
                            break
                        }
                        continue
                    }
                    consecutiveErrors = 0

                    val transportState = transportResp.getOrNull()?.let { extractXmlTagValue(it, "CurrentTransportState") }.orEmpty()
                    val posXml = posResp.getOrNull().orEmpty()
                    val relTime = extractXmlTagValue(posXml, "RelTime")
                    val trackDur = extractXmlTagValue(posXml, "TrackDuration")

                    val parsedPos = parseUpnpTimeToMs(relTime)
                    val parsedDur = parseUpnpTimeToMs(trackDur)
                    if (parsedDur > 0L) currentTrackDurationMs = parsedDur
                    if (parsedPos >= 0L) lastKnownPositionMs = parsedPos

                    val isPlaying = transportState.equals("PLAYING", ignoreCase = true)
                    val isBuffering = transportState.equals("TRANSITIONING", ignoreCase = true)
                    if (isPlaying) {
                        hasObservedPlayingForCurrentTrack = true
                    }
                    lastKnownPlaying = isPlaying

                    val isStopped = transportState.equals("STOPPED", ignoreCase = true) ||
                        transportState.equals("NO_MEDIA_PRESENT", ignoreCase = true)

                    val endedNaturally = isStopped && hasObservedPlayingForCurrentTrack && !trackEndDispatched
                    if (endedNaturally) {
                        trackEndDispatched = true
                        runCatching {
                            onStatusUpdate(
                                RemotePlaybackStatus(
                                    isPlaying = false,
                                    isBuffering = false,
                                    positionMs = currentTrackDurationMs,
                                    durationMs = currentTrackDurationMs,
                                    volume = lastKnownVolume,
                                    trackEnded = true,
                                ),
                            )
                        }
                        runCatching { onTrackEnded() }
                    } else {
                        runCatching {
                            onStatusUpdate(
                                RemotePlaybackStatus(
                                    isPlaying = isPlaying,
                                    isBuffering = isBuffering,
                                    positionMs = lastKnownPositionMs,
                                    durationMs = currentTrackDurationMs,
                                    volume = lastKnownVolume,
                                    trackEnded = false,
                                ),
                            )
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    consecutiveErrors++
                    if (consecutiveErrors >= 5) {
                        activeDevice = null
                        runCatching { onConnectionLost("Lost connection to ${device.name}") }
                        break
                    }
                }
            }
        }
    }

    private fun seekInternal(avUrl: String, positionMs: Long): Boolean {
        val target = formatMsToUpnpTime(positionMs)
        return sendSoapAction(
            controlUrl = avUrl,
            serviceType = SERVICE_AV_TRANSPORT,
            action = "Seek",
            bodyXml = "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$target</Target>",
        ).isSuccess
    }

    private fun fetchVolumeInternal(rcUrl: String): Float? {
        val resp = sendSoapAction(
            controlUrl = rcUrl,
            serviceType = SERVICE_RENDERING_CONTROL,
            action = "GetVolume",
            bodyXml = "<InstanceID>0</InstanceID><Channel>Master</Channel>",
        ).getOrNull() ?: return null
        val volInt = extractXmlTagValue(resp, "CurrentVolume")?.toIntOrNull() ?: return null
        return (volInt / 100f).coerceIn(0f, 1f)
    }

    private fun sendSoapAction(
        controlUrl: String,
        serviceType: String,
        action: String,
        bodyXml: String,
    ): Result<String> {
        val envelope = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
            append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
            append("<s:Body>")
            append("<u:$action xmlns:u=\"$serviceType\">")
            append(bodyXml)
            append("</u:$action>")
            append("</s:Body>")
            append("</s:Envelope>")
        }

        return try {
            val request = Request.Builder()
                .url(controlUrl)
                .header("SOAPACTION", "\"$serviceType#$action\"")
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .header("User-Agent", "Mona/1.0 UPnP/1.1 Android")
                .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()

            okHttp.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Result.failure(IllegalStateException("SOAP $action HTTP ${response.code}"))
                } else {
                    Result.success(text)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun buildDidlLiteMetadata(
        track: TrackEntity,
        audioUrl: String,
        artUrl: String?,
        mimeType: String,
    ): String {
        val durationStr = if (track.durationMs > 0L) formatMsToUpnpTime(track.durationMs) else null
        val dlnaMime = if (mimeType.equals("audio/opus", ignoreCase = true)) "audio/ogg" else mimeType
        val protocolInfo = "http-get:*:$dlnaMime:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        return buildString {
            append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" ")
            append("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
            append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" ")
            append("xmlns:dlna=\"urn:schemas-dlna-org:metadata-1-0/\">")
            append("<item id=\"${escapeXml(track.id)}\" parentID=\"0\" restricted=\"1\">")
            append("<dc:title>${escapeXml(track.title)}</dc:title>")
            append("<upnp:artist>${escapeXml(track.artist)}</upnp:artist>")
            append("<dc:creator>${escapeXml(track.artist)}</dc:creator>")
            if (track.album.isNotBlank()) {
                append("<upnp:album>${escapeXml(track.album)}</upnp:album>")
            }
            if (!artUrl.isNullOrBlank()) {
                append("<upnp:albumArtURI dlna:profileID=\"JPEG_LRG\">${escapeXml(artUrl)}</upnp:albumArtURI>")
            }
            append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
            append("<res protocolInfo=\"$protocolInfo\"")
            if (durationStr != null) append(" duration=\"$durationStr\"")
            if (track.fileSizeBytes > 0L) append(" size=\"${track.fileSizeBytes}\"")
            append(">${escapeXml(audioUrl)}</res>")
            append("</item>")
            append("</DIDL-Lite>")
        }
    }

    private fun parseDeviceDescriptionXml(locationUrl: String, xml: String): CastDevice? {
        return runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

            var friendlyName = ""
            var manufacturer = ""
            var udn = ""
            var deviceType = ""
            var inService = false
            var currentServiceType = ""
            var currentControlUrl = ""
            var avTransportUrl: String? = null
            var renderingControlUrl: String? = null
            var currentTag = ""

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name.orEmpty().lowercase(Locale.US)
                        if (currentTag == "service") {
                            inService = true
                            currentServiceType = ""
                            currentControlUrl = ""
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val text = parser.text?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            when {
                                !inService && currentTag == "friendlyname" && friendlyName.isEmpty() -> friendlyName = text
                                !inService && currentTag == "manufacturer" && manufacturer.isEmpty() -> manufacturer = text
                                !inService && currentTag == "udn" && udn.isEmpty() -> udn = text
                                !inService && currentTag == "devicetype" && deviceType.isEmpty() -> deviceType = text
                                inService && currentTag == "servicetype" -> currentServiceType = text
                                inService && currentTag == "controlurl" -> currentControlUrl = text
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val endTag = parser.name.orEmpty().lowercase(Locale.US)
                        if (endTag == "service") {
                            if (currentServiceType.contains("AVTransport", ignoreCase = true) && currentControlUrl.isNotBlank()) {
                                avTransportUrl = resolveUrl(locationUrl, currentControlUrl)
                            } else if (currentServiceType.contains("RenderingControl", ignoreCase = true) && currentControlUrl.isNotBlank()) {
                                renderingControlUrl = resolveUrl(locationUrl, currentControlUrl)
                            }
                            inService = false
                        }
                        currentTag = ""
                    }
                }
                eventType = parser.next()
            }

            if (avTransportUrl == null) return@runCatching null
            val cleanName = friendlyName.ifBlank { manufacturer.ifBlank { "Wi-Fi TV" } }
            val lower = "$cleanName $deviceType $manufacturer".lowercase(Locale.US)
            val formFactor = if (lower.contains("speaker") || lower.contains("soundbar") || lower.contains("audio") || lower.contains("sonos")) {
                CastDeviceFormFactor.SPEAKER
            } else {
                CastDeviceFormFactor.TV
            }

            CastDevice(
                id = "dlna_${udn.ifBlank { locationUrl }}",
                name = cleanName,
                protocol = CastProtocol.UPNP_DLNA,
                formFactor = formFactor,
                locationUrl = locationUrl,
                avTransportControlUrl = avTransportUrl,
                renderingControlUrl = renderingControlUrl,
                manufacturer = manufacturer,
            )
        }.getOrNull()
    }

    private fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String {
        return runCatching {
            URI(baseUrl).resolve(relativeOrAbsolute).toString()
        }.getOrElse {
            if (relativeOrAbsolute.startsWith("http", ignoreCase = true)) {
                relativeOrAbsolute
            } else {
                val base = baseUrl.substringBefore("/", baseUrl)
                "$base/${relativeOrAbsolute.trimStart('/')}"
            }
        }
    }

    private fun extractHeader(rawResponse: String, headerName: String): String? {
        val prefix = "$headerName:"
        return rawResponse.lineSequence()
            .firstOrNull { it.trimStart().startsWith(prefix, ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
    }

    private fun formatMsToUpnpTime(ms: Long): String {
        val totalSecs = (ms.coerceAtLeast(0L) / 1000L)
        val h = totalSecs / 3600L
        val m = (totalSecs % 3600L) / 60L
        val s = totalSecs % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    fun release() {
        stopDiscovery()
        pollJob?.cancel()
        scope.cancel()
    }

    companion object {
        private const val SERVICE_AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
        private const val SERVICE_RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"

        fun extractXmlTagValue(xml: String, tagName: String): String? {
            if (xml.isBlank() || tagName.isBlank()) return null
            return runCatching {
                val regex = Regex(
                    "<(?:[a-zA-Z0-9_]+:)?$tagName[^>]*>(.*?)</(?:[a-zA-Z0-9_]+:)?$tagName>",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                )
                regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
            }.getOrNull()
        }

        fun parseUpnpTimeToMs(timeStr: String?): Long {
            if (timeStr.isNullOrBlank() || timeStr.equals("NOT_IMPLEMENTED", ignoreCase = true)) return -1L
            val clean = timeStr.trim().substringBefore('.')
            val parts = clean.split(':')
            if (parts.size != 3) return -1L
            val hours = parts[0].toLongOrNull() ?: return -1L
            val mins = parts[1].toLongOrNull() ?: return -1L
            val secs = parts[2].toLongOrNull() ?: return -1L
            if (hours < 0L || mins < 0L || secs < 0L) return -1L
            return ((hours * 3600L) + (mins * 60L) + secs) * 1000L
        }
    }
}
