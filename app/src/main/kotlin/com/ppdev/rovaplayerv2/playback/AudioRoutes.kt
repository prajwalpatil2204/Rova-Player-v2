package com.ppdev.rovaplayerv2.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import com.ppdev.rovaplayerv2.domain.AudioOutput
import com.ppdev.rovaplayerv2.domain.OutputType
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

internal fun Context.audioRoutes() = callbackFlow {
    val manager = getSystemService(AudioManager::class.java)!!
    fun refresh() {
        // Connected devices alone don't tell us which device is routed for media.
        val active = if (Build.VERSION.SDK_INT >= 33) runCatching {
            val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            manager.getAudioDevicesForAttributes(media).map { it.id }
        }.getOrNull().orEmpty() else emptyList()
        val devices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        trySend(devices.map { device ->
            val (type, label) = classify(device)
            AudioOutput(label, type, device.sampleRates.sorted(), device.channelCounts.sorted(),
                device.encodings.map(::encoding).filterNotNull(), device.id in active)
        }.sortedByDescending { it.active })
    }
    val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }
    manager.registerAudioDeviceCallback(callback, null)
    refresh()
    awaitClose { manager.unregisterAudioDeviceCallback(callback) }
}

private fun classify(device: AudioDeviceInfo): Pair<OutputType, String> {
    if (Build.VERSION.SDK_INT >= 31) {
        when (device.type) {
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                return OutputType.Bluetooth to "Bluetooth"
        }
    }
    return when (device.type) {
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> OutputType.Usb to "USB audio"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> OutputType.Bluetooth to "Bluetooth"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> OutputType.Wired to "Headphones"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputType.Speaker to "Phone speaker"
        else -> OutputType.Other to device.productName.toString().ifBlank { "Audio output" }
    }
}

private fun encoding(value: Int): String? {
    if (Build.VERSION.SDK_INT >= 31) {
        when (value) {
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> return "PCM 24 packed"
            AudioFormat.ENCODING_PCM_32BIT -> return "PCM 32"
            AudioFormat.ENCODING_MP3 -> return "MP3"
            AudioFormat.ENCODING_AC4 -> return "AC-4"
        }
    }
    return when (value) {
        AudioFormat.ENCODING_PCM_8BIT -> "PCM 8"
        AudioFormat.ENCODING_PCM_16BIT -> "PCM 16"
        AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
        AudioFormat.ENCODING_AC3 -> "AC-3"
        AudioFormat.ENCODING_E_AC3 -> "E-AC-3"
        AudioFormat.ENCODING_E_AC3_JOC -> "E-AC-3 JOC"
        else -> null
    }
}
