package app.x3pro.voice

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Routes the microphone to the car's / headset's Bluetooth hands-free (HFP/SCO) mic and back.
 *
 * Why this is needed: when the phone is paired with the car, the default mic is still the PHONE's
 * (in a pocket, bag or mount). Starting a SCO link makes every recording app -- including the
 * system SpeechRecognizer -- use the car's microphone.
 *
 * Trade-off (inherent to Bluetooth): while SCO is open, A2DP music drops to call quality, so the
 * route is held only while capturing a command and released BEFORE the answer is spoken.
 *
 * MAIN THREAD ONLY. Reference counted: call [release] exactly once per [acquire], even when
 * acquire reported false (the route is then simply not opened).
 */
object BluetoothMicRouter {

    private const val TAG = "BtMicRouter"
    private const val SETTLE_MS = 1_200L

    private enum class State { IDLE, CONNECTING, ACTIVE }

    private val main = Handler(Looper.getMainLooper())
    private var state = State.IDLE
    private var holders = 0
    private val waiters = ArrayList<(Boolean) -> Unit>()
    private var receiver: BroadcastReceiver? = null
    private var timeout: Runnable? = null
    private var settle: Runnable? = null
    private var usingCommunicationDevice = false

    /** True when a Bluetooth hands-free device is connected and can carry the mic. */
    @SuppressLint("MissingPermission")
    fun available(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val am = app.getSystemService(AudioManager::class.java) ?: return false
        if (Build.VERSION.SDK_INT >= 31) {
            return runCatching { communicationDevice(am) != null }.getOrDefault(false)
        }
        return runCatching {
            val adapter: BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter
            adapter?.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED
        }.getOrDefault(false)
    }

    fun isActive(): Boolean = state == State.ACTIVE

    /** The Bluetooth input device to hand to AudioRecord.setPreferredDevice (null = default mic). */
    fun preferredInputDevice(ctx: Context): AudioDeviceInfo? {
        val am = ctx.applicationContext.getSystemService(AudioManager::class.java) ?: return null
        return runCatching {
            am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { isBluetoothVoice(it.type) }
        }.getOrNull()
    }

    fun acquire(ctx: Context, timeoutMs: Long = 3_500L, onReady: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        holders++
        when (state) {
            State.ACTIVE -> onReady(true)
            State.CONNECTING -> waiters += onReady
            State.IDLE -> {
                waiters += onReady
                begin(app, timeoutMs)
            }
        }
    }

    fun release(ctx: Context) {
        if (holders > 0) holders--
        if (holders == 0 && state != State.IDLE) stopRoute(ctx.applicationContext)
    }

    // ---------------------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun begin(app: Context, timeoutMs: Long) {
        state = State.CONNECTING
        val am = app.getSystemService(AudioManager::class.java)
        if (am == null || !available(app)) {
            Log.i(TAG, "no Bluetooth hands-free device available")
            finish(app, false)
            return
        }
        timeout = Runnable {
            Log.w(TAG, "SCO did not come up within ${timeoutMs}ms -> phone mic")
            finish(app, false)
        }.also { main.postDelayed(it, timeoutMs) }

        registerScoReceiver(app)

        var started = false
        if (Build.VERSION.SDK_INT >= 31) {
            val device = runCatching { communicationDevice(am) }.getOrNull()
            if (device != null && runCatching { am.setCommunicationDevice(device) }.getOrDefault(false)) {
                usingCommunicationDevice = true
                started = true
                // No dependable "link is up" callback on 12+: the SCO broadcast usually arrives within
                // a second; otherwise assume ready after a short settle time.
                settle = Runnable { finish(app, true) }.also { main.postDelayed(it, SETTLE_MS) }
            }
        }
        if (!started) {
            usingCommunicationDevice = false
            runCatching {
                am.startBluetoothSco()
                am.isBluetoothScoOn = true
                started = true
            }.onFailure { Log.w(TAG, "startBluetoothSco failed", it) }
        }
        if (!started) finish(app, false)
    }

    private fun finish(app: Context, ok: Boolean) {
        if (state != State.CONNECTING) return
        cancelTimers()
        state = if (ok) State.ACTIVE else State.IDLE
        if (!ok) closeRoute(app)
        val w = waiters.toList()
        waiters.clear()
        w.forEach { runCatching { it(ok) } }
    }

    private fun stopRoute(app: Context) {
        cancelTimers()
        closeRoute(app)
        state = State.IDLE
        val w = waiters.toList()
        waiters.clear()
        w.forEach { runCatching { it(false) } }
    }

    @Suppress("DEPRECATION")
    private fun closeRoute(app: Context) {
        unregisterScoReceiver(app)
        val am = app.getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 31 && usingCommunicationDevice) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            runCatching { am.stopBluetoothSco() }
            runCatching { am.isBluetoothScoOn = false }
        }
        usingCommunicationDevice = false
    }

    private fun cancelTimers() {
        timeout?.let { main.removeCallbacks(it) }; timeout = null
        settle?.let { main.removeCallbacks(it) }; settle = null
    }

    private fun registerScoReceiver(app: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val st = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1)
                if (st == AudioManager.SCO_AUDIO_STATE_CONNECTED) finish(app, true)
            }
        }
        receiver = r
        runCatching {
            // ACTION_SCO_AUDIO_STATE_UPDATED is a protected system broadcast.
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(r, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(r, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED))
            }
        }.onFailure { receiver = null }
    }

    private fun unregisterScoReceiver(app: Context) {
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
    }

    private fun communicationDevice(am: AudioManager): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < 31) return null
        return am.availableCommunicationDevices.firstOrNull { isBluetoothVoice(it.type) }
    }

    private fun isBluetoothVoice(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
}
