package com.example.cast

enum class CastProtocol {
    GOOGLE_CAST,
    UPNP_DLNA,
}

enum class CastDeviceFormFactor {
    TV,
    SPEAKER,
}

/**
 * Unified model for any Wi-Fi TV or speaker discovered via Google Cast or UPnP/DLNA.
 */
data class CastDevice(
    val id: String,
    val name: String,
    val protocol: CastProtocol,
    val formFactor: CastDeviceFormFactor = CastDeviceFormFactor.TV,
    val routeId: String? = null,
    val locationUrl: String? = null,
    val avTransportControlUrl: String? = null,
    val renderingControlUrl: String? = null,
    val manufacturer: String = "",
)

/**
 * Live playback snapshot reported by the active remote TV/Cast renderer.
 */
data class RemotePlaybackStatus(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.5f,
    val trackEnded: Boolean = false,
)

/**
 * UI state exposed to DevicesSheet and PlaybackController.
 */
data class CastUiState(
    val isScanning: Boolean = false,
    val discoveredDevices: List<CastDevice> = emptyList(),
    val connectedDevice: CastDevice? = null,
    val connectingDeviceId: String? = null,
    val tvVolume: Float = 0.5f,
    val errorMessage: String? = null,
) {
    val isCasting: Boolean
        get() = connectedDevice != null
}
