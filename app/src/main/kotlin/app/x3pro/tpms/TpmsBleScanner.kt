package app.x3pro.tpms

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * ماسح BLE لحساسات TPMS الخارجية.
 *
 * الحساسات تبث إعلاناتها فقط ولا تقبل اتصالاً، لذلك لا اقتران ولا GATT:
 * نستمع، نفك الحزمة، ونسلّم القراءة. المسح بلا مرشحات خدمة حتى لا
 * تفوتنا عائلات تعلن بلا خدمة، والفرز يتم في [TpmsParsers].
 *
 * الصلاحيات: أندرويد 12+ يحتاج BLUETOOTH_SCAN (وBLUETOOTH_CONNECT لقراءة
 * عنوان الجهاز)، وما قبله يحتاج موقعاً دقيقاً لنتائج المسح.
 */
class TpmsBleScanner(
    context: Context,
    private val onReading: (TpmsReading) -> Unit,
    private val onError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var scanning = false

    /** آخر قراءة لكل حساس، لمنع إغراق الواجهة بتكرار الحزمة نفسها. */
    private val lastBySensor = mutableMapOf<String, TpmsReading>()

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val reading = TpmsParsers.parse(result) ?: return
            val previous = lastBySensor[reading.sensorId]
            val unchanged = previous != null &&
                previous.pressureKpa == reading.pressureKpa &&
                previous.temperatureC == reading.temperatureC &&
                reading.timestampMs - previous.timestampMs < 10_000L
            if (unchanged) return
            lastBySensor[reading.sensorId] = reading
            handler.post { onReading(reading) }
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            handler.post { onError("فشل مسح البلوتوث (رمز $errorCode)") }
        }
    }

    fun missingPermissions(): List<String> {
        val needed = if (Build.VERSION.SDK_INT >= 31) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return needed.filter {
            ContextCompat.checkSelfPermission(appContext, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun start(lowLatency: Boolean = false): Boolean {
        if (scanning) return true
        if (missingPermissions().isNotEmpty()) {
            onError("صلاحيات البلوتوث غير ممنوحة")
            return false
        }
        val adapter = (appContext.getSystemService(Context.BLUETOOTH_SERVICE)
            as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onError("البلوتوث غير مفعّل")
            return false
        }
        scanner = adapter.bluetoothLeScanner ?: run {
            onError("هذا الهاتف لا يدعم BLE")
            return false
        }
        val settings = ScanSettings.Builder()
            .setScanMode(
                if (lowLatency) ScanSettings.SCAN_MODE_LOW_LATENCY
                else ScanSettings.SCAN_MODE_BALANCED
            )
            .setReportDelay(0)
            .build()
        // مرشح فارغ واحد = سماع كل الإعلانات، والفرز في المفككات.
        scanner?.startScan(listOf(ScanFilter.Builder().build()), settings, callback)
        scanning = true
        return true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!scanning) return
        runCatching { scanner?.stopScan(callback) }
        scanning = false
    }

    fun isScanning(): Boolean = scanning
}
