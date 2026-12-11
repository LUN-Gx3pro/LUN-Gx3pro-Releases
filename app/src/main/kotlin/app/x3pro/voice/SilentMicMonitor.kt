package app.x3pro.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * "Silent" listening gate: reads the mic with a plain [AudioRecord] (16 kHz) and only wakes the speech
 * recognizer when the energy looks like speech (see [EnergyGate]: avg > 1400 for 3 frames, adaptive).
 * The recognizer is NOT run continuously, which removes the start "beep" every second, the audio
 * focus ducking, and most of the battery cost.
 *
 * One-shot: when speech energy is detected it releases the mic and calls [onSpeech] (main thread), so the
 * recognizer can take the microphone. Create/start it again afterwards.
 *
 * Phone calls: while the audio mode is IN_CALL / RINGTONE / IN_COMMUNICATION it releases the mic and
 * polls, then silently resumes when the call ends.
 *
 * OS silencing: since Android 11 an app that is not "in use" (screen off, no foreground service of type
 * microphone) is fed digital zeros. That is detected (5 s of exact zeros) and reported as
 * [Status.SILENCED] so the caller can promote the foreground service / fall back.
 */
class SilentMicMonitor(
    context: Context,
    private val gate: EnergyGate,
    private val preferredInput: (() -> AudioDeviceInfo?)? = null,
    private val onSpeech: () -> Unit,
    private val onStatus: (Status) -> Unit,
) {
    enum class Status { RUNNING, SILENCED, UNAVAILABLE }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0
    private var thread: Thread? = null

    fun start() {
        stop()
        val gen = ++generation
        gate.reset()
        thread = Thread({ loop(gen) }, "SilentMicMonitor").apply { isDaemon = true; start() }
    }

    fun stop() {
        generation++
        val t = thread ?: return
        thread = null
        // The loop exits within one 20 ms read; wait briefly so the mic is really free for the recognizer.
        if (Thread.currentThread() !== t) runCatching { t.join(250) }
    }

    private fun post(gen: Int, block: () -> Unit) {
        main.post { if (gen == generation) block() }
    }

    private fun loop(gen: Int) {
        val frame = ShortArray(FRAME_SAMPLES)
        var record: AudioRecord? = null
        var failures = 0
        var zeroFrames = 0
        var reported: Status? = null
        try {
            while (gen == generation) {
                if (inCall()) {
                    release(record); record = null
                    reported = null
                    sleep(1_500)
                    continue
                }
                if (record == null) {
                    record = createRecord()
                    if (record == null) {
                        failures++
                        if (failures >= MAX_FAILURES) {
                            Log.w(TAG, "microphone unavailable after $failures attempts")
                            post(gen) { onStatus(Status.UNAVAILABLE) }
                            return
                        }
                        sleep(800L * failures.coerceAtMost(4))
                        continue
                    }
                    failures = 0
                    zeroFrames = 0
                    gate.reset()
                }
                val n = record.read(frame, 0, frame.size)
                if (n <= 0) {
                    // stopped by the system (another app took the mic) -- re-create
                    release(record); record = null
                    failures++
                    sleep(300)
                    continue
                }
                val avg = EnergyGate.averageAbs(frame, n)

                if (avg == 0) zeroFrames++ else zeroFrames = 0
                if (zeroFrames >= SILENCED_FRAMES) {
                    if (reported != Status.SILENCED) {
                        reported = Status.SILENCED
                        Log.w(TAG, "mic delivers only zeros (silenced by the OS in background?)")
                        post(gen) { onStatus(Status.SILENCED) }
                    }
                } else if (zeroFrames == 0 && reported != Status.RUNNING) {
                    reported = Status.RUNNING
                    post(gen) { onStatus(Status.RUNNING) }
                }

                if (gate.feed(avg)) {
                    release(record); record = null   // free the mic BEFORE the recognizer starts
                    post(gen) { onSpeech() }
                    return
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "monitor loop failed", e)
            post(gen) { onStatus(Status.UNAVAILABLE) }
        } finally {
            release(record)
        }
    }

    @SuppressLint("MissingPermission") // checked just below
    private fun createRecord(): AudioRecord? {
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, FRAME_SAMPLES * 2 * 4),
            )
        } catch (e: Exception) {
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        preferredInput?.invoke()?.let { dev -> runCatching { rec.setPreferredDevice(dev) } }
        return try {
            rec.startRecording()
            if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec else { rec.release(); null }
        } catch (e: Exception) {
            runCatching { rec.release() }
            null
        }
    }

    private fun release(rec: AudioRecord?) {
        if (rec == null) return
        runCatching { rec.stop() }
        runCatching { rec.release() }
    }

    private fun inCall(): Boolean {
        val mode = app.getSystemService(AudioManager::class.java)?.mode ?: return false
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun sleep(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) { /* generation check ends the loop */ }
    }

    companion object {
        private const val TAG = "SilentMicMonitor"
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 320          // 20 ms
        private const val SILENCED_FRAMES = 250        // 5 s of exact zeros
        private const val MAX_FAILURES = 6
    }
}
