package app.x3pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import app.x3pro.accessibility.HeadUnitServerAccessibilityService
import app.x3pro.link.CarSession
import app.x3pro.link.SocketTransport
import app.x3pro.connection.CarLink
import app.x3pro.connection.WirelessPhase
import app.x3pro.diagnostics.DiagnosticLogger
import app.x3pro.settings.AppSettings
import app.x3pro.wireless.CarHello
import app.x3pro.wireless.CarMatch
import app.x3pro.wireless.NearbyDevice
import app.x3pro.wireless.RememberedCar
import app.x3pro.wireless.WirelessLink
import app.x3pro.wireless.findCar
import java.net.InetAddress
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import app.x3pro.MainActivity
import app.x3pro.R
import app.x3pro.connection.ConnectionPhase
import app.x3pro.connection.ConnectionSnapshot
import app.x3pro.connection.ConnectionStateHolder
import app.x3pro.BuildConfig
import app.x3pro.diagnostics.AdbHandshakeProbe
import app.x3pro.diagnostics.UsbSnifferDiagnostic

/**
 * Keeps the USB link alive while the app is backgrounded (screen off is
 * expected and fine; this does NOT force the screen
 * on, only holds a partial wake lock so the CPU doesn't doze mid-read).
 * Currently only drives [UsbSnifferDiagnostic]; swap in the real protocol
 * once Phase 3 lands.
 */
class UsbLinkForegroundService : Service() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }


    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var sniffer: UsbSnifferDiagnostic? = null
    private var adbProbe: AdbHandshakeProbe? = null
    private var session: CarSession? = null
    private var pendingProjection: Pair<Int, Intent>? = null
    private var pendingAccessory: UsbAccessory? = null
    private var resumeActiveMode: ((UsbAccessory) -> Unit)? = null
    private var detachStopRunnable: Runnable? = null
    // Confirmed from real logs (chatgpt-status.md "EIO" findings): the
    // Mirror transport dies with "read failed: EIO" after sustained use,
    // at a different request count every time -- not a fixed timeout or
    // counter, looks like CarbitLink itself dropping the link. Previously
    // this always fell straight to stopSelfCleanly(), which is the actual
    // mechanism behind the long-standing "have to manually toggle head
    // unit server" complaint. The accessory is usually still physically
    // attached when this happens (unlike a real unplug, which the
    // detachReceiver below already handles separately with its own grace
    // period) -- reusing the already-granted [pendingAccessory] avoids
    // re-triggering Android's accessory chooser (see maybeScheduleReconnect's
    // comment for why a *fresh* openAccessory() retry loop was avoided
    // before). Capped and backed off so a permanently-dead link still gives
    // up instead of retrying forever.
    private var transportReconnectAttempts = 0
    private var transportReconnectRunnable: Runnable? = null
    private var stopping = false

    // --- wireless (Wi-Fi Direct) ---
    private val wirelessLog by lazy { DiagnosticLogger(this, "wireless") }
    private var wirelessLink: WirelessLink? = null
    private var wirelessTarget: RememberedCar? = null
    private var connectingTo: String? = null
    private var carHost: Pair<String, InetAddress?>? = null
    private var reconnectUntil = 0L
    private var wirelessStreamed = false
    private var wirelessTimeout: Runnable? = null

    private val stateListener: (ConnectionSnapshot) -> Unit = { updateNotification(it) }

    // Shouldn't keep running (and showing a notification) indefinitely once
    // actually unplugged from the car -- 30s grace in case it's a brief
    // reseat, then quietly stop: no lingering service, no lingering AA
    // reconnect loop, notification gone.
    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "USB_ACCESSORY_DETACHED -- stopping in 30s unless reattached")
            detachStopRunnable?.let { handler.removeCallbacks(it) }
            val runnable = Runnable {
                Log.i(TAG, "detachStopRunnable: still unplugged after 30s, stopping")
                stopping = true
                stopSelfCleanly()
            }
            detachStopRunnable = runnable
            handler.postDelayed(runnable, 30_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        ConnectionStateHolder.addListener(stateListener)
        val filter = IntentFilter(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            detachReceiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand: action=${intent?.action}")
        when (intent?.action) {
            ACTION_START_SNIFFER -> handleStart(intent) { accessory -> beginSniffing(accessory) }
            ACTION_START_ADB_PROBE -> handleStart(intent) { accessory -> beginAdbProbe(accessory) }
            ACTION_START_SESSION -> handleStart(intent) { accessory -> beginSession(accessory) }
            ACTION_START_WIRELESS -> {
                val address = intent.getStringExtra(EXTRA_CAR_ADDRESS)
                val name = intent.getStringExtra(EXTRA_CAR_NAME) ?: address
                beginWireless(if (address != null) RememberedCar(name ?: address, address) else AppSettings.wirelessCar(this))
            }
            ACTION_PROJECTION_GRANTED -> onProjectionGranted(intent)
            ACTION_PROMOTE_MIC -> promoteMicType()
            ACTION_STOP -> {
                Log.i(TAG, "onStartCommand: ACTION_STOP")
                stopping = true
                stopSelfCleanly()
            }
        }
        return START_NOT_STICKY
    }

    // ---- microphone foreground type (voice assistant while the screen is off) -------------------
    //
    // Android 11+ silences the microphone for an app that is in the background unless it runs a
    // foreground service of type "microphone". The link used to start with CONNECTED_DEVICE only, so the
    // wake word / assistant went deaf as soon as the phone's screen turned off. Android 14+ only allows
    // starting that type while the app is visible (or in a few exempt cases), so: try with it, fall back
    // without it, and add it later ([promoteMicType]) the next time the app is on screen.
    private var fgBaseType = 0

    private fun micGranted(): Boolean = Build.VERSION.SDK_INT >= 30 &&
        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun enterForeground(baseType: Int) {
        fgBaseType = baseType
        val notification = buildNotification(ConnectionStateHolder.snapshot)
        if (micGranted()) {
            try {
                startForeground(NOTIFICATION_ID, notification, baseType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                micTypeActive = true
                foregroundRunning = true
                return
            } catch (e: Exception) {
                // SecurityException / ForegroundServiceStartNotAllowedException: not allowed from the background
                Log.w(TAG, "startForeground with microphone type refused (${e.javaClass.simpleName}); continuing without it")
            }
        }
        micTypeActive = false
        startForeground(NOTIFICATION_ID, notification, baseType)
        foregroundRunning = true
    }

    private fun promoteMicType() {
        if (!foregroundRunning || micTypeActive || !micGranted()) return
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(ConnectionStateHolder.snapshot),
                fgBaseType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
            micTypeActive = true
            Log.i(TAG, "promoted foreground service to include the microphone type")
        } catch (e: Exception) {
            Log.w(TAG, "could not add microphone type now (${e.javaClass.simpleName}); retry when the app is visible")
        }
    }

    private fun handleStart(intent: Intent, begin: (UsbAccessory) -> Unit) {
        val accessory = androidx.core.content.IntentCompat.getParcelableExtra(
            intent,
            UsbManager.EXTRA_ACCESSORY,
            UsbAccessory::class.java,
        )
        if (accessory == null) {
            Log.w(TAG, "handleStart: ${intent.action} with no EXTRA_ACCESSORY")
            return
        }
        Log.i(TAG, "handleStart: ${intent.action} with accessory=${accessory.manufacturer}/${accessory.model}")
        pendingAccessory = accessory
        detachStopRunnable?.let { handler.removeCallbacks(it) }
        detachStopRunnable = null
        // A fresh connect request from outside (user action, accessory
        // attach) -- not an internal transport-failure retry -- so the
        // backoff/stop state from any earlier reconnect attempt no longer
        // applies.
        transportReconnectRunnable?.let { handler.removeCallbacks(it) }
        transportReconnectRunnable = null
        transportReconnectAttempts = 0
        stopping = false
        // CRASH SEEN ON REAL HARDWARE (internal protocol notes): starting a
        // connectedDevice-typed foreground service throws SecurityException
        // once the accessory's permission grant has lapsed (e.g. it was
        // unplugged between the intent being sent and this running). Don't
        // let that take the whole app down.
        val started = try {
            // Explicit type: the manifest also lists mediaProjection, which needs consent first.
            enterForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "startForeground(connectedDevice) refused -- accessory permission likely lapsed", e)
            ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.ERROR, lastError = getString(R.string.ui_svc_no_usb_permission)) }
            stopSelf()
            false
        }
        if (started) {
            acquireWakeLock()
            begin(accessory)
        }
    }

    private fun beginSniffing(accessory: UsbAccessory) {
        if (!BuildConfig.DEBUG) { beginSession(accessory); return }
        Log.i(TAG, "beginSniffing: ${accessory.manufacturer}/${accessory.model}")
        adbProbe?.stop()
        sniffer?.stop()
        val s = UsbSnifferDiagnostic(this)
        sniffer = s
        resumeActiveMode = ::beginSniffing
        s.start(accessory)
    }

    private fun beginAdbProbe(accessory: UsbAccessory) {
        if (!BuildConfig.DEBUG) { beginSession(accessory); return }
        Log.i(TAG, "beginAdbProbe: ${accessory.manufacturer}/${accessory.model}")
        sniffer?.stop()
        adbProbe?.stop()
        val p = AdbHandshakeProbe(this)
        adbProbe = p
        resumeActiveMode = ::beginAdbProbe
        p.start(accessory)
    }

    private fun beginSession(accessory: UsbAccessory) {
        Log.i(TAG, "beginSession: ${accessory.manufacturer}/${accessory.model}")
        sniffer?.stop()
        adbProbe?.stop()
        session?.stop()
        val s = CarSession(this, accessory, phoneActions) { reason ->
            handler.post {
                Log.i(TAG, "session ended: $reason")
                session = null
                if (!stopping && isTransportIoFailure(reason) && pendingAccessory != null) {
                    scheduleTransportReconnect()
                } else {
                    stopSelfCleanly()
                }
            }
        }
        session = s
        if (!s.start()) {
            session = null
            ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.ERROR, lastError = "openAccessory() returned null") }
            // openAccessory() can fail this way for a beat right after a
            // physical USB-C reconnect (uevent port0-partner "add" lands a
            // few hundred ms before the accessory is actually openable) --
            // confirmed live: a reconnect attempt landed here mid-retry
            // sequence and this unconditionally called stopSelfCleanly(),
            // throwing away the remaining retry budget even though the
            // accessory physically came back ~4s later. Route through the
            // same retry path as a transport read/write failure instead of
            // giving up on the first miss.
            if (!stopping && pendingAccessory != null) {
                scheduleTransportReconnect()
            } else {
                stopSelfCleanly()
            }
            return
        }
        pendingProjection?.let { (code, data) ->
            pendingProjection = null
            applyProjection(code, data)
        }
    }

    private fun onProjectionGranted(intent: Intent) {
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = androidx.core.content.IntentCompat.getParcelableExtra(
            intent,
            EXTRA_RESULT_DATA,
            Intent::class.java,
        ) ?: return
        if (session == null) {
            // Consent can arrive before the session's foreground start; hold it until then.
            pendingProjection = code to data
            if (pendingAccessory == null) {
                // Started only for this; nothing to attach to yet.
                runCatching {
                    startForeground(NOTIFICATION_ID, buildNotification(ConnectionStateHolder.snapshot),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                }
                stopSelfCleanly()
            }
            return
        }
        applyProjection(code, data)
    }

    private fun applyProjection(code: Int, data: Intent) {
        try {
            // Android 14-16+: include CONNECTED_DEVICE only when a USB accessory is active;
            // wireless sessions use MEDIA_PROJECTION directly so the system doesn't reject it.
            val projType = if (pendingAccessory != null) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            enterForeground(projType)
            val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            if (projection != null) session?.setProjection(projection)
        } catch (e: Exception) {
            Log.w(TAG, "applyProjection failed", e)
        }
    }

    private val phoneActions = object : CarSession.PhoneActions {
        override fun back() {
            HeadUnitServerAccessibilityService.instance?.backOnPhone()
                ?: Log.w(TAG, "back ignored: accessibility service off")
        }

        override fun requestScreenCapture() {
            val ctx = this@UsbLinkForegroundService
            val intent = Intent(ctx, ProjectionRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }.onFailure { Log.w(TAG, "requestScreenCapture failed", it) }
            // Android may silently block activity starts from the background; the notification always works.
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID_CAPTURE, NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_slideshow)
                .setContentTitle(getString(R.string.ui_svc_capture_title))
                .setContentText(getString(R.string.ui_svc_capture_text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(PendingIntent.getActivity(ctx, 1, intent, PendingIntent.FLAG_IMMUTABLE))
                .build())
        }
    }

    override fun onDestroy() {
        foregroundRunning = false
        micTypeActive = false
        session?.stop()
        session = null
        ConnectionStateHolder.removeListener(stateListener)
        detachStopRunnable?.let { handler.removeCallbacks(it) }
        detachStopRunnable = null
        runCatching { unregisterReceiver(detachReceiver) }
        sniffer?.stop()
        adbProbe?.stop()
        releaseWakeLock()
        super.onDestroy()
    }

    /**
     * There was never a "Disconnect"/"Exit" control anywhere in the app --
     * the only user-facing way to end a session was unplugging the USB
     * cable (which the detach receiver above deliberately waits 30s on, in
     * case it's a brief reseat). Swiping X3Pro away from recents does
     * NOT call onDestroy() on its own -- without overriding this, the
     * foreground service (and the whole USB/AA session underneath it) just
     * keeps running invisibly in the background. That's "X3Pro won't
     * close cleanly": swiping it away looks like closing it, but the stale
     * session stays alive and wedged, which is exactly the kind of state
     * that then needs the head-unit-server toggle to actually break.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "onTaskRemoved: app swiped away -- stopping session")
        stopping = true
        stopSelfCleanly()
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Called by the sniffer/transport layer (via ConnectionStateHolder) on
     * link loss. No auto-retry here (holding/retrying the accessory blocked
     * Android's app chooser on the next plug-in) -- just release everything;
     * [detachReceiver] handles the real "give it 30s in case it's a brief
     * reseat" grace period off the actual USB detach event instead.
     */
    private fun maybeScheduleReconnect(snapshot: ConnectionSnapshot) {
        if (snapshot.phase != ConnectionPhase.ERROR) return
        stopSelfCleanly()
    }

    /** Transport-level read/write failure, as opposed to a clean close or a real unplug. */
    private fun isTransportIoFailure(reason: String): Boolean =
        reason.contains("read failed", ignoreCase = true) || reason.contains("write failed", ignoreCase = true)

    private fun scheduleTransportReconnect() {
        val accessory = pendingAccessory ?: return
        if (transportReconnectAttempts >= MAX_TRANSPORT_RECONNECT_ATTEMPTS) {
            Log.w(TAG, "scheduleTransportReconnect: giving up after $transportReconnectAttempts attempts")
            stopSelfCleanly()
            return
        }
        transportReconnectAttempts++
        val delayMs = TRANSPORT_RECONNECT_BASE_DELAY_MS * (1L shl (transportReconnectAttempts - 1))
        Log.i(TAG, "scheduleTransportReconnect: attempt $transportReconnectAttempts in ${delayMs}ms")
        val runnable = Runnable {
            transportReconnectRunnable = null
            if (!stopping) beginSession(accessory)
        }
        transportReconnectRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun stopSelfCleanly() {
        transportReconnectRunnable?.let { handler.removeCallbacks(it) }
        transportReconnectRunnable = null
        closeWireless(disconnect = true)
        session?.stop()
        session = null
        sniffer?.stop()
        adbProbe?.stop()
        adbProbe = null
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        if (wifiLock?.isHeld == true) return
        val wm = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java) ?: return
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = runCatching {
            wm.createWifiLock(mode, "lun:car_wifi").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    private fun acquireWakeLock() {
        acquireWifiLock()
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "x3pro:usb-link").apply {
            setReferenceCounted(false)
            acquire(/* no timeout — released explicitly on stop/destroy */)
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.ui_svc_channel_usb_link), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun updateNotification(snapshot: ConnectionSnapshot) {
        maybeScheduleReconnect(snapshot)
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(snapshot))
    }

    private fun buildNotification(snapshot: ConnectionSnapshot): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, UsbLinkForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val statusText = when (snapshot.phase) {
            ConnectionPhase.DISCONNECTED -> getString(R.string.ui_svc_status_disconnected)
            ConnectionPhase.ATTACHED -> getString(R.string.ui_svc_status_attached)
            ConnectionPhase.SNIFFING -> getString(R.string.ui_svc_status_sniffing, snapshot.bytesRead)
            ConnectionPhase.STREAMING -> getString(R.string.ui_svc_status_streaming)
            ConnectionPhase.RECONNECTING -> getString(R.string.ui_svc_status_reconnecting, snapshot.reconnectAttempts)
            ConnectionPhase.ERROR -> getString(R.string.ui_svc_status_error, snapshot.lastError ?: getString(R.string.ui_svc_status_error_unknown))
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("LUN-Gx3pro")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.ui_svc_stop), stopIntent)
            .build()
    }

    // --- wireless orchestration (ported/adapted from AA-Bridge) ---

    private fun beginWireless(target: RememberedCar?) {
        startWirelessForeground()
        if (target == null) {
            wirelessLog.log("start wireless ignored: no car")
            if (session == null) stopSelfCleanly()
            return
        }
        wirelessLog.log("start wireless: looking for '${target.name}' ${target.address}")
        stopping = false
        acquireWakeLock()
        closeWireless(disconnect = false)
        wirelessTarget = target
        wirelessStreamed = false
        wirelessSessionFailures = 0
        ConnectionStateHolder.update {
            it.copy(link = CarLink.WIRELESS, wireless = WirelessPhase.SEARCHING, phase = ConnectionPhase.DISCONNECTED,
                carName = target.name, lastError = null)
        }
        startWirelessSession()
        wirelessLink = WirelessLink(this, wirelessLog, wirelessListener).also { it.scan() }
        armWirelessTimeout(SEARCH_TIMEOUT_MS) { endWireless(WirelessPhase.NOT_FOUND) }
    }

    private fun startWirelessForeground() {
        val type = if (Build.VERSION.SDK_INT >= 30) {
            val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val hasLoc = androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.ACCESS_FINE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    this, android.Manifest.permission.ACCESS_COARSE_LOCATION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            when {
                androidx.core.content.ContextCompat.checkSelfPermission(
                    this, android.Manifest.permission.BLUETOOTH_CONNECT
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                hasLoc -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                hasMic -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
        } else if (Build.VERSION.SDK_INT >= 29) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else 0
        runCatching { enterForeground(type) }
            .onFailure { Log.w(TAG, "wireless startForeground failed", it) }
    }

    private fun startWirelessSession() {
        session?.stop()
        session = null
        lateinit var s: CarSession
        s = CarSession(this, null, phoneActions) { reason -> handler.post { if (session === s) onWirelessSessionEnded(reason) } }
        session = s
        s.startWireless()
    }

    private val wirelessListener = object : WirelessLink.Listener {
        override fun onPeers(peers: List<NearbyDevice>) {
            val target = wirelessTarget ?: return
            if (connectingTo != null || carHost != null) return
            when (val match = findCar(peers, target)) {
                is CarMatch.Found -> {
                    connectingTo = match.device.address
                    ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.CONNECTING) }
                    wirelessLink?.connect(match.device.address)
                    armWirelessTimeout(CONNECT_TIMEOUT_MS) { onAttemptFailed() }
                }
                is CarMatch.SameName -> {
                    connectingTo = match.device.address
                    ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.CONNECTING) }
                    wirelessLink?.connect(match.device.address)
                    armWirelessTimeout(CONNECT_TIMEOUT_MS) { onAttemptFailed() }
                }
                CarMatch.None -> {}
            }
        }

        override fun onCarReachable(host: String, local: InetAddress?) {
            carHost = host to local
            ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.CONNECTING) }
            armWirelessTimeout(CONNECT_TIMEOUT_MS) { onAttemptFailed() }
            sendHello(host, local)
        }

        override fun onGroupLost() {
            carHost = null
            connectingTo = null
            if (stopping || wirelessTarget == null) return
            if (!wirelessStreamed) { wirelessLink?.scan(); return }
            wirelessLog.log("link lost -- reconnecting for up to ${RECONNECT_WINDOW_MS / 1000}s")
            reconnectUntil = android.os.SystemClock.elapsedRealtime() + RECONNECT_WINDOW_MS
            ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.RECONNECTING) }
            startWirelessSession()
            wirelessLink?.scan()
            armWirelessTimeout(RECONNECT_WINDOW_MS) { endWireless(WirelessPhase.IDLE) }
        }

        override fun onWifiOff() = endWireless(WirelessPhase.WIFI_OFF)
    }

    private var wirelessSessionFailures = 0

    /** CarbitLink's package first for fast Geely/CarbitLink handshake; own package as fallback. */
    private fun sendHello(host: String, local: InetAddress?, preferCarbitLink: Boolean = true) {
        Thread({
            val before = SocketTransport.accepted
            val order = if (preferCarbitLink) {
                listOf("carbitlink" to CarHello.CARBITLINK_PACKAGE, "own" to packageName)
            } else {
                listOf("own" to packageName, "carbitlink" to CarHello.CARBITLINK_PACKAGE)
            }
            for ((label, pkg) in order) {
                val answered = CarHello.send(host, local, pkg)
                val until = android.os.SystemClock.elapsedRealtime() + HELLO_WAIT_MS
                while (SocketTransport.accepted == before && android.os.SystemClock.elapsedRealtime() < until) Thread.sleep(100)
                if (SocketTransport.accepted > before) {
                    wirelessLog.log("hello answered: $label (reply=$answered)")
                    handler.post { onWirelessStreaming() }
                    return@Thread
                }
                wirelessLog.log("hello as $label: no connect-back (reply=$answered)")
            }
            handler.post { if (carHost?.first == host) onAttemptFailed() }
        }, "car-hello").start()
    }

    private fun onAttemptFailed() {
        val phase = afterFailedAttempt(reconnectUntil, android.os.SystemClock.elapsedRealtime())
        if (phase != null) { endWireless(phase); return }
        wirelessLog.log("attempt failed -- scanning again inside the reconnect window")
        connectingTo = null
        carHost = null
        wirelessLink?.disconnect()
        handler.postDelayed({ if (!stopping) wirelessLink?.scan() }, 700L)
    }

    private fun onWirelessStreaming() {
        val target = wirelessTarget ?: return
        cancelWirelessTimeout()
        reconnectUntil = 0L
        wirelessSessionFailures = 0
        wirelessStreamed = true
        AppSettings.setWirelessCar(this, target)
        ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.IDLE, phase = ConnectionPhase.STREAMING) }
        wirelessLog.log("streaming to '${target.name}' -- remembered")
    }

    private fun onWirelessSessionEnded(reason: String) {
        session = null
        if (stopping || wirelessLink == null) return
        wirelessSessionFailures++
        wirelessLog.log("wireless session ended (#$wirelessSessionFailures): $reason")
        if (reconnectUntil == 0L) {
            reconnectUntil = android.os.SystemClock.elapsedRealtime() + RECONNECT_WINDOW_MS
        }
        val host = carHost ?: return
        if (wirelessSessionFailures >= 4) {
            wirelessLog.log("too many session drops -- resetting Wi-Fi Direct group")
            wirelessSessionFailures = 0
            onAttemptFailed()
            return
        }
        handler.postDelayed({
            if (stopping || wirelessLink == null) return@postDelayed
            startWirelessSession()
            sendHello(host.first, host.second, preferCarbitLink = true)
        }, 1_500L)
    }

    private fun endWireless(phase: WirelessPhase) {
        wirelessLog.log("wireless ended: $phase")
        ConnectionStateHolder.update { it.copy(wireless = phase) }
        stopping = true
        stopSelfCleanly()
    }

    private fun closeWireless(disconnect: Boolean) {
        cancelWirelessTimeout()
        wirelessLink?.let { if (disconnect) it.disconnect(); it.close() }
        wirelessLink = null
        wirelessTarget = null
        connectingTo = null
        carHost = null
        reconnectUntil = 0L
    }

    private fun armWirelessTimeout(ms: Long, onTimeout: () -> Unit) {
        cancelWirelessTimeout()
        val r = Runnable { wirelessTimeout = null; onTimeout() }
        wirelessTimeout = r
        handler.postDelayed(r, ms)
    }

    private fun cancelWirelessTimeout() {
        wirelessTimeout?.let { handler.removeCallbacks(it) }
        wirelessTimeout = null
    }

    companion object {
        private const val TAG = "UsbLinkForegroundService"
        private const val CHANNEL_ID = "usb_link"
        private const val NOTIFICATION_ID = 1
        private const val NOTIFICATION_ID_CAPTURE = 2
        private const val MAX_TRANSPORT_RECONNECT_ATTEMPTS = 4
        private const val TRANSPORT_RECONNECT_BASE_DELAY_MS = 2_000L

        const val ACTION_START_SNIFFER = "app.x3pro.service.action.START_SNIFFER"
        const val ACTION_START_ADB_PROBE = "app.x3pro.service.action.START_ADB_PROBE"
        const val ACTION_STOP = "app.x3pro.service.action.STOP"
        const val ACTION_PROMOTE_MIC = "app.x3pro.service.action.PROMOTE_MIC"

        @Volatile private var foregroundRunning = false
        @Volatile private var micTypeActive = false

        /** True while the link service runs with the microphone foreground type (assistant works screen-off). */
        fun isMicForeground(): Boolean = foregroundRunning && micTypeActive

        /**
         * Ask the running link service to add the microphone type. No-op when the service isn't running or
         * already has it. Safe to call from anywhere; only succeeds while the app is visible on Android 14+.
         */
        fun promoteMic(context: Context) {
            if (!foregroundRunning || micTypeActive) return
            runCatching {
                context.startService(
                    Intent(context, UsbLinkForegroundService::class.java).setAction(ACTION_PROMOTE_MIC)
                )
            }
        }
        const val ACTION_START_SESSION = "app.x3pro.service.action.START_SESSION"
        const val ACTION_PROJECTION_GRANTED = "app.x3pro.service.action.PROJECTION_GRANTED"
        private const val SEARCH_TIMEOUT_MS = 90_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val RECONNECT_WINDOW_MS = 180_000L
        private const val HELLO_WAIT_MS = 1_800L
        const val ACTION_START_WIRELESS = "app.x3pro.service.action.START_WIRELESS"
        const val EXTRA_CAR_ADDRESS = "car_address"
        const val EXTRA_CAR_NAME = "car_name"

        /** Inside the reconnect window a failed attempt retries; otherwise it ends as FAILED. */
        internal fun afterFailedAttempt(reconnectUntil: Long, now: Long): WirelessPhase? =
            if (now < reconnectUntil) null else WirelessPhase.FAILED

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }
}
