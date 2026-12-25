package dev.pimobile

import android.content.Context
import android.media.*
import android.os.Build
import android.os.Handler
import android.os.Looper

/** Own communication mode only for the lifetime of the foreground call. */
@Suppress("DEPRECATION")
internal class CallRoute(context: Context) : AudioDeviceCallback() {
    private val manager = context.getSystemService(AudioManager::class.java)
    val attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes).build()
    private val originalMode = manager.mode
    private val originalSpeaker = manager.isSpeakerphoneOn
    private var active = false
    private var speaker = false

    fun open() {
        if (originalMode != AudioManager.MODE_NORMAL) return
        active = true
        manager.requestAudioFocus(focus)
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        manager.registerAudioDeviceCallback(this, Handler(Looper.getMainLooper()))
        route()
    }

    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = route()
    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = route()

    private fun route() {
        if (!active) return
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val devices = manager.availableCommunicationDevices
                val external = devices.any { it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER &&
                    it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                if (external && speaker) {
                    manager.clearCommunicationDevice()
                    speaker = false
                } else if (!external && !speaker) {
                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let {
                        speaker = manager.setCommunicationDevice(it)
                    }
                }
            } else {
                val external = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE)
                }
                manager.isSpeakerphoneOn = !external
            }
        }
    }

    fun close() {
        if (!active) return
        active = false
        runCatching { manager.unregisterAudioDeviceCallback(this) }
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                if (speaker) manager.clearCommunicationDevice()
            } else manager.isSpeakerphoneOn = originalSpeaker
        }
        runCatching { if (manager.mode == AudioManager.MODE_IN_COMMUNICATION) manager.mode = originalMode }
        runCatching { manager.abandonAudioFocusRequest(focus) }
    }
}
