package com.example.playback

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import androidx.mediarouter.media.MediaRouter

data class SelectableAudioOutput(
    val id: String,
    val name: String,
    val subtitle: String,
    val kind: AudioOutputKind,
    val isSelected: Boolean,
    val isMediaRouterRoute: Boolean = true,
)

/**
 * Compact audio output switcher helper:
 * 1. Android 14+ (API 34+): opens the native system Output Switcher via MediaRouter2.showSystemOutputSwitcher().
 * 2. Android 11-13 (API 30-33): tries SystemUI's LAUNCH_MEDIA_OUTPUT_DIALOG safely if resolved.
 * 3. Fallback on any OEM/older build: returns false so Mona displays its compact in-app glass Output Switcher
 *    pop-up instead of kicking the user out to full Bluetooth Settings.
 */
object AudioOutputSwitcher {

    private const val ACTION_SYSTEM_MEDIA_OUTPUT_DIALOG =
        "com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG"
    private const val EXTRA_PACKAGE_NAME = "package_name"

    fun openSystemOutputSwitcher(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val shown = runCatching {
                MediaRouter2.getInstance(context).showSystemOutputSwitcher()
            }.getOrDefault(false)
            if (shown) return true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(ACTION_SYSTEM_MEDIA_OUTPUT_DIALOG)
                .putExtra(EXTRA_PACKAGE_NAME, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching {
                context.packageManager.resolveActivity(intent, 0) != null
            }.getOrDefault(false)
            if (resolved) {
                val started = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (started) return true
            }
        }

        return false
    }

    /**
     * Opens system Bluetooth Settings ONLY when the user explicitly taps "Pair new device"
     * inside Mona's compact Output Switcher pop-up.
     */
    fun openBluetoothPairSettings(context: Context) {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun loadAvailableOutputs(context: Context): List<SelectableAudioOutput> {
        val result = mutableListOf<SelectableAudioOutput>()
        val seenIds = mutableSetOf<String>()

        runCatching {
            val router = MediaRouter.getInstance(context)
            val selectedRoute = router.selectedRoute
            router.routes.forEach { route ->
                if (!route.isEnabled || route.isSystemRoute.not() && route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_UNKNOWN) {
                    // Keep standard system & Bluetooth/speaker routes cleanly
                }
                val isBluetooth = route.isBluetooth ||
                    route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH_A2DP
                val isWired = route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_WIRED_HEADSET ||
                    route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_WIRED_HEADPHONES ||
                    route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_USB_HEADSET ||
                    route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_USB_DEVICE ||
                    route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_USB_ACCESSORY
                val isPhone = route.isDefault || route.isDeviceSpeaker

                if (isBluetooth || isWired || isPhone) {
                    val kind = when {
                        isBluetooth -> AudioOutputKind.BLUETOOTH
                        isWired -> AudioOutputKind.WIRED
                        else -> AudioOutputKind.PHONE_SPEAKER
                    }
                    val subtitle = when (kind) {
                        AudioOutputKind.BLUETOOTH -> "Bluetooth"
                        AudioOutputKind.WIRED -> "Wired / USB Audio"
                        else -> "This phone"
                    }
                    val displayName = route.name?.trim().orEmpty().ifBlank {
                        when (kind) {
                            AudioOutputKind.BLUETOOTH -> "Bluetooth Audio"
                            AudioOutputKind.WIRED -> "Wired Headphones"
                            else -> "Phone Speaker"
                        }
                    }
                    if (seenIds.add(route.id)) {
                        result.add(
                            SelectableAudioOutput(
                                id = route.id,
                                name = displayName,
                                subtitle = subtitle,
                                kind = kind,
                                isSelected = route.id == selectedRoute.id,
                                isMediaRouterRoute = true,
                            ),
                        )
                    }
                }
            }
        }

        // Supplement with AudioManager output devices if MediaRouter returned fewer than expected
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null) {
            val devices = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
            val hasPhone = result.any { it.kind == AudioOutputKind.PHONE_SPEAKER }
            if (!hasPhone) {
                result.add(
                    SelectableAudioOutput(
                        id = "audio_phone_speaker",
                        name = "Phone Speaker",
                        subtitle = "This phone",
                        kind = AudioOutputKind.PHONE_SPEAKER,
                        isSelected = result.none { it.isSelected },
                        isMediaRouterRoute = false,
                    ),
                )
            }
            devices.forEach { dev ->
                val kind = when {
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            (dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET || dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) ->
                        AudioOutputKind.BLUETOOTH
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        dev.type == AudioDeviceInfo.TYPE_USB_DEVICE ->
                        AudioOutputKind.WIRED
                    else -> null
                } ?: return@forEach

                val name = dev.productName?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: when (kind) {
                    AudioOutputKind.BLUETOOTH -> "Bluetooth Audio"
                    AudioOutputKind.WIRED -> "Wired Audio"
                    else -> "Phone Speaker"
                }
                val alreadyExists = result.any {
                    it.kind == kind && it.name.equals(name, ignoreCase = true)
                }
                if (!alreadyExists) {
                    result.add(
                        SelectableAudioOutput(
                            id = "audio_dev_${dev.id}",
                            name = name,
                            subtitle = if (kind == AudioOutputKind.BLUETOOTH) "Bluetooth" else "Wired / USB Audio",
                            kind = kind,
                            isSelected = false,
                            isMediaRouterRoute = false,
                        ),
                    )
                }
            }
        }

        // Order: selected first, then Bluetooth, Wired, Phone Speaker
        return result.sortedWith(
            compareByDescending<SelectableAudioOutput> { it.isSelected }
                .thenBy {
                    when (it.kind) {
                        AudioOutputKind.BLUETOOTH -> 0
                        AudioOutputKind.WIRED -> 1
                        AudioOutputKind.PHONE_SPEAKER -> 2
                        else -> 3
                    }
                },
        )
    }

    fun selectOutput(context: Context, output: SelectableAudioOutput): Boolean {
        if (output.isMediaRouterRoute) {
            return runCatching {
                val router = MediaRouter.getInstance(context)
                val target = router.routes.firstOrNull { it.id == output.id } ?: return false
                router.selectRoute(target)
                true
            }.getOrDefault(false)
        }
        return false
    }

    fun getMusicVolume01(context: Context): Float {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0.7f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        return cur.toFloat() / max.toFloat()
    }

    fun setMusicVolume01(context: Context, fraction: Float) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (fraction.coerceIn(0f, 1f) * max).toInt().coerceIn(0, max)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
    }
}
