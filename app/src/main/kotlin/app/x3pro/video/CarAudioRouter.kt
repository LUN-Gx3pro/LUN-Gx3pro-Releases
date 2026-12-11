package app.x3pro.video

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import app.x3pro.settings.AppSettings

/**
 * Routes our own media audio (the YouTube WebView, the radio and Quran players) to the
 * car's Bluetooth speakers, the same path Android Auto audio already uses.
 *
 * Why this is needed: CarbitLink's USB wire protocol carries no audio (see
 * AaAudioPlayer / claude/roadmap.md), so sound reaches the car over the car's
 * own Bluetooth A2DP. Android Auto works because AaAudioPlayer explicitly
 * points its AudioTrack at the A2DP device, which also wakes A2DP out of its
 * "suspended" state. YouTube and the players used default routing, so with A2DP idle
 * their sound fell back to the phone's own speaker.
 *
 * ExoPlayer (radio, Quran) can be pointed at the device directly via
 * [preferredDevice] + setPreferredAudioDevice. A WebView gives no such API,
 * so [start] also plays a continuous silent track pinned to A2DP: that keeps
 * the A2DP media route active for the whole session, which pulls the
 * WebView's own media onto it instead of the phone speaker.
 *
 * All of this honours the existing "Mic / speaker for Android Auto" setting
 * (BT preferred vs device-only): device-only or no A2DP connected -> no
 * steering, audio stays on the phone as before.
 */
class CarAudioRouter(private val context: Context) {

    private var keepAlive: AudioTrack? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    /** The car's Bluetooth A2DP output, or null when not BT-preferred / not connected. */
    fun preferredDevice(): AudioDeviceInfo? {
        if (AppSettings.aaAudioRoute(context) != AppSettings.AaAudioRoute.BT_PREFERRED) return null
        val am = context.getSystemService(AudioManager::class.java) ?: return null
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    }

    /** Begin holding the A2DP media route active (for WebView audio especially). */
    fun start() {
        if (running) return
        val device = preferredDevice() ?: return
        running = true
        val sampleRate = 44_100
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        runCatching { track.preferredDevice = device }
        track.setVolume(0f) // silent -- it exists only to keep A2DP routed
        track.play()
        keepAlive = track
        Log.i(TAG, "car audio route held on A2DP (${device.productName})")
        thread = Thread {
            val silence = ShortArray(minBuf / 2)
            while (running) {
                val n = track.write(silence, 0, silence.size)
                if (n < 0) break
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.let { runCatching { it.join(300) } }
        thread = null
        keepAlive?.let { runCatching { it.stop() }; runCatching { it.release() } }
        keepAlive = null
    }

    private companion object {
        const val TAG = "CarAudioRouter"
    }
}
