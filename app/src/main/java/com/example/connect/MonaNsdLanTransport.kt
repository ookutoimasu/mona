package com.example.connect

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Local Wi-Fi peer discovery & direct LAN RPC transport via Android NsdManager (_monaconnect._tcp).
 * Allows Phone <-> Phone discovery, playback control, and local-only file streaming on the same Wi-Fi
 * even when no Firebase RTDB URL or internet connection is available.
 */
class MonaNsdLanTransport(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? =
        runCatching { context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager }.getOrNull()

    private val resolveMutex = Mutex()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val lanHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    private val peersByServiceName = ConcurrentHashMap<String, MonaPeerDevice>()
    private val _lanPeers = MutableStateFlow<List<MonaPeerDevice>>(emptyList())
    val lanPeers: StateFlow<List<MonaPeerDevice>> = _lanPeers.asStateFlow()

    @Volatile
    private var myDeviceId: String = ""

    @Volatile
    private var registeredServiceName: String? = null

    @Volatile
    private var registrationListener: NsdManager.RegistrationListener? = null

    @Volatile
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    @Synchronized
    fun registerService(
        deviceId: String,
        deviceName: String,
        formFactor: MonaDeviceFormFactor,
        port: Int,
        lanToken: String,
        isPlaying: Boolean,
        trackSummary: String,
    ) {
        val manager = nsdManager ?: return
        if (port !in 1..65535 || deviceId.isBlank() || lanToken.isBlank()) return
        myDeviceId = deviceId

        unregisterService()

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "Mona-${deviceId.take(6)}"
            serviceType = MONA_CONNECT_NSD_SERVICE_TYPE
            setPort(port)
            setAttribute("id", deviceId.take(24))
            setAttribute("nm", deviceName.take(32))
            setAttribute("tp", formFactor.name)
            setAttribute("tk", lanToken.take(24))
            setAttribute("pl", if (isPlaying) "1" else "0")
            setAttribute("tr", trackSummary.take(48))
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
            }
        }
        registrationListener = listener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            registrationListener = null
        }
    }

    @Synchronized
    fun unregisterService() {
        val manager = nsdManager ?: return
        val listener = registrationListener ?: return
        registrationListener = null
        registeredServiceName = null
        runCatching { manager.unregisterService(listener) }
    }

    @Synchronized
    fun startDiscovery(localDeviceId: String) {
        val manager = nsdManager ?: return
        myDeviceId = localDeviceId
        if (discoveryListener != null) return

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceName == registeredServiceName) return
                scope.launch {
                    resolvePeer(serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                peersByServiceName.remove(serviceInfo.serviceName)
                publishPeers()
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener = null
            }
        }

        discoveryListener = listener
        runCatching {
            manager.discoverServices(MONA_CONNECT_NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            discoveryListener = null
        }
    }

    @Synchronized
    fun stopDiscovery() {
        val manager = nsdManager ?: return
        val listener = discoveryListener
        discoveryListener = null
        if (listener != null) {
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        peersByServiceName.clear()
        _lanPeers.value = emptyList()
    }

    fun restartDiscovery(localDeviceId: String) {
        stopDiscovery()
        startDiscovery(localDeviceId)
    }

    private suspend fun resolvePeer(serviceInfo: NsdServiceInfo) {
        val manager = nsdManager ?: return
        resolveMutex.withLock {
            val resolved = withTimeoutOrNull(3_500L) {
                suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
                    val listener = object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            if (cont.isActive) cont.resume(info)
                        }
                    }
                    runCatching {
                        @Suppress("DEPRECATION")
                        manager.resolveService(serviceInfo, listener)
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } ?: return

            @Suppress("DEPRECATION")
            val hostAddr = resolved.host
            if (!MonaConnectSecurity.isPrivateLanAddress(hostAddr)) return
            val hostIp = hostAddr?.hostAddress ?: return
            val port = resolved.port
            if (port !in 1..65535) return

            val attrs = resolved.attributes.orEmpty()
            val peerId = attrs["id"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
            if (peerId.isBlank() || peerId == myDeviceId) return

            val peerName = attrs["nm"]?.toString(Charsets.UTF_8)?.trim().orEmpty().ifBlank { resolved.serviceName }
            val peerType = MonaDeviceFormFactor.fromWire(attrs["tp"]?.toString(Charsets.UTF_8))
            val token = attrs["tk"]?.toString(Charsets.UTF_8)?.trim().orEmpty().ifBlank { null }
            val playing = attrs["pl"]?.toString(Charsets.UTF_8) == "1"
            val summary = attrs["tr"]?.toString(Charsets.UTF_8).orEmpty()

            peersByServiceName[resolved.serviceName] = MonaPeerDevice(
                deviceId = peerId,
                name = peerName,
                type = peerType,
                lastSeenMs = System.currentTimeMillis(),
                localHost = hostIp,
                localPort = port,
                lanToken = token,
                isPlaying = playing,
                currentTrackSummary = summary,
                isOnlineCloud = false,
                isSameWifi = true,
            )
            publishPeers()
        }
    }

    private fun publishPeers() {
        _lanPeers.value = peersByServiceName.values
            .distinctBy { it.deviceId }
            .sortedBy { it.name.lowercase() }
    }

    suspend fun sendLanCommand(
        peer: MonaPeerDevice,
        command: MonaRemoteCommand,
    ): Boolean = withContext(Dispatchers.IO) {
        val host = peer.localHost ?: return@withContext false
        val token = peer.lanToken ?: return@withContext false
        if (!MonaConnectSecurity.isPrivateLanIpv4(host) || peer.localPort !in 1..65535) {
            return@withContext false
        }
        val url = "http://$host:${peer.localPort}/$token/connect/command"
        runCatching {
            val req = Request.Builder()
                .url(url)
                .post(command.toJson().toString().toRequestBody(jsonMediaType))
                .build()
            lanHttpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun fetchLanState(peer: MonaPeerDevice): MonaRemotePlaybackState? = withContext(Dispatchers.IO) {
        val host = peer.localHost ?: return@withContext null
        val token = peer.lanToken ?: return@withContext null
        if (!MonaConnectSecurity.isPrivateLanIpv4(host) || peer.localPort !in 1..65535) {
            return@withContext null
        }
        val url = "http://$host:${peer.localPort}/$token/connect/state"
        runCatching {
            val req = Request.Builder().url(url).get().build()
            lanHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string() ?: return@runCatching null
                MonaRemotePlaybackState.fromJson(JSONObject(body))
            }
        }.getOrNull()
    }

    fun release() {
        unregisterService()
        stopDiscovery()
        scope.cancel()
    }
}
