package app.x3pro.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Result of the last fault-code scan shown on screen. */
enum class DtcScanState { NOT_SCANNED, DONE, FAILED }

data class ObdSnapshot(
    val connected: Boolean = false,
    val status: String = "",
    val speedKmh: Int? = null,
    val rpm: Int? = null,
    val coolantC: Int? = null,
    val loadPct: Int? = null,
    val batteryV: String? = null,
    val dtcs: List<String> = emptyList(),
    val dtcState: DtcScanState = DtcScanState.NOT_SCANNED,
)

class ObdClient(
    private val context: Context,
    private val deviceAddress: String?,
    private val onUpdate: (ObdSnapshot) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var requestDtcScan = false
    @Volatile private var requestDtcClear = false
    @Volatile private var requestAdvDiag = false
    @Volatile private var advOnProgress: ((String) -> Unit)? = null
    @Volatile private var advOnComplete: ((String, File?) -> Unit)? = null
    private var thread: Thread? = null
    private var socket: BluetoothSocket? = null
    private var snapshot = ObdSnapshot()

    fun start() {
        if (running) return
        if (deviceAddress.isNullOrBlank()) {
            emit(snapshot.copy(connected = false, status = "no_device"))
            return
        }
        if (Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            emit(snapshot.copy(connected = false, status = "no_permission"))
            return
        }
        running = true
        thread = Thread({ loop(deviceAddress) }, "ObdClient").apply { isDaemon = true; start() }
    }

    fun scanFaults() { requestDtcScan = true }
    /** Clears the list on screen only; nothing is sent to the car (no OBD service 04). */
    fun clearFaults() { requestDtcClear = true }

    /**
     * Runs a safe, read-only ELM327 + ECU/BCM capability scan and saves the
     * resulting report to `filesDir/diagnostics/obd_bcm_report.txt`.
     */
    fun runAdvancedDiagnostics(
        onProgress: (String) -> Unit,
        onComplete: (report: String, savedFile: File?) -> Unit,
    ) {
        advOnProgress = onProgress
        advOnComplete = onComplete
        if (!running || !snapshot.connected) {
            val report = buildDisconnectedDiagReport()
            val file = saveReportToFile(report)
            main.post {
                onProgress(report)
                onComplete(report, file)
            }
            return
        }
        requestAdvDiag = true
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        thread?.interrupt()
        thread = null
    }

    private fun emit(s: ObdSnapshot) {
        snapshot = s
        main.post { onUpdate(s) }
    }

    @SuppressLint("MissingPermission")
    private fun loop(address: String) {
        val adapter: BluetoothAdapter? =
            context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            emit(snapshot.copy(connected = false, status = "bt_off"))
            return
        }
        while (running) {
            try {
                emit(snapshot.copy(connected = false, status = "connecting"))
                val dev = adapter.getRemoteDevice(address)
                val sock = dev.createRfcommSocketToServiceRecord(SPP_UUID)
                socket = sock
                sock.connect()
                val inp = sock.inputStream
                val out = sock.outputStream

                for (cmd in listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATSP0")) {
                    sendCmd(inp, out, cmd, 500)
                }
                emit(snapshot.copy(connected = true, status = "connected"))

                while (running) {
                    if (requestDtcClear) {
                        requestDtcClear = false
                        emit(snapshot.copy(dtcs = emptyList(), dtcState = DtcScanState.NOT_SCANNED))
                    }
                    if (requestDtcScan) {
                        requestDtcScan = false
                        val rawDtc = sendCmd(inp, out, "03", 900)
                        // Only a positive mode-03 reply ("43...") counts: silence or NO DATA is not "no faults".
                        val ok = rawDtc.contains("43") && !rawDtc.startsWith("7F")
                        emit(snapshot.copy(
                            dtcs = if (ok) parseDtcs(rawDtc) else emptyList(),
                            dtcState = if (ok) DtcScanState.DONE else DtcScanState.FAILED,
                        ))
                    }
                    if (requestAdvDiag) {
                        requestAdvDiag = false
                        executeAdvancedDiagnostics(inp, out)
                    }

                    val spd = parseOneByte(sendCmd(inp, out, "010D", 350), "410D")
                    val rpm = parseRpm(sendCmd(inp, out, "010C", 350))
                    val cool = parseOneByte(sendCmd(inp, out, "0105", 350), "4105")?.let { it - 40 }
                    val load = parseOneByte(sendCmd(inp, out, "0104", 350), "4104")?.let { (it * 100) / 255 }
                    val volt = parseVoltage(sendCmd(inp, out, "ATRV", 350))

                    emit(snapshot.copy(
                        connected = true,
                        status = "connected",
                        speedKmh = spd ?: snapshot.speedKmh,
                        rpm = rpm ?: snapshot.rpm,
                        coolantC = cool ?: snapshot.coolantC,
                        loadPct = load ?: snapshot.loadPct,
                        batteryV = volt ?: snapshot.batteryV,
                    ))
                    Thread.sleep(150)
                }
            } catch (e: Exception) {
                Log.w(TAG, "OBD link error: ${e.message}")
                runCatching { socket?.close() }
                socket = null
                emit(snapshot.copy(connected = false, status = "disconnected"))
                if (running) runCatching { Thread.sleep(2500) }
            }
        }
    }

    private fun executeAdvancedDiagnostics(inp: InputStream, out: OutputStream) {
        val sb = StringBuilder()
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        sb.appendLine("=== LUN-Gx3pro Advanced Diagnostics (Read-Only) ===")
        sb.appendLine("Timestamp: $ts")
        sb.appendLine("Adapter Address: ${deviceAddress ?: "N/A"}")
        sb.appendLine()

        fun postLog(line: String) {
            sb.appendLine(line)
            val text = sb.toString()
            main.post { advOnProgress?.invoke(text) }
        }

        val probes = listOf(
            "ATI" to "Adapter Identity",
            "ATRV" to "Battery Voltage",
            "ATDP" to "Active Protocol",
            "ATDPN" to "Protocol Number",
            "0100" to "Supported PIDs [01-20]",
            "0120" to "Supported PIDs [21-40]",
            "0140" to "Supported PIDs [41-60]",
            "03" to "Stored Fault Codes (DTC)",
            "0902" to "Vehicle VIN Probe",
        )

        postLog("[1/2] Standard ELM327 & ECU Probe:")
        try {
            for ((cmd, label) in probes) {
                if (!running) break
                val resp = sendRawCmd(inp, out, cmd, 900)
                postLog("  $cmd ($label) -> ${resp.ifBlank { "<NO RESPONSE>" }}")
            }
        } catch (e: java.io.IOException) {
            postLog("  adapter connection lost during the scan: ${e.message}")
        }

        postLog("")
        postLog("[2/2] BCM header probe (ReadDataByIdentifier F190 only):")
        // Only physical request IDs, and ONLY service 0x22 (read). No 0x10 session change and no 7DF
        // functional broadcast: a UDS request sent to every ECU at once is not "read-only" in practice.
        val bcmHeaders = listOf("ATSH740", "ATSH7C0")
        try {
            for (hdr in bcmHeaders) {
                if (!running) break
                val hdrResp = sendRawCmd(inp, out, hdr, 500)
                val didResp = sendRawCmd(inp, out, "22F190", 650)
                postLog("  $hdr -> Set:$hdrResp | 22F190:$didResp")
            }
        } catch (e: java.io.IOException) {
            postLog("  adapter connection lost during the scan: ${e.message}")
        } finally {
            // Always restore the default broadcast header so the live readings keep working.
            runCatching { sendRawCmd(inp, out, "ATSH7DF", 400) }
        }

        val finalReport = sb.toString()
        val saved = saveReportToFile(finalReport)
        main.post { advOnComplete?.invoke(finalReport, saved) }
    }

    private fun buildDisconnectedDiagReport(): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine("=== LUN-Gx3pro Advanced Diagnostics (Read-Only) ===")
            appendLine("Timestamp: $ts")
            appendLine("Adapter Address: ${deviceAddress ?: "لم يتم اختيار جهاز OBD"}")
            appendLine("Status: ${snapshot.status.ifBlank { "غير متصل" }}")
            appendLine()
            appendLine("تعذر بدء فحص وحدات السيارة لأن محول ELM327 غير متصل حالياً.")
            appendLine("تأكد من:")
            appendLine("1. تشغيل البلوتوث واختيار قارئ OBD-II من الإعدادات.")
            appendLine("2. توصيل القارئ بمنفذ السيارة وتشغيل السويتش (ACC / ON).")
            appendLine("3. الضغط على 'بدء الفحص' مرة أخرى بعد ظهور حالة متصل.")
        }
    }

    private fun saveReportToFile(content: String): File? = runCatching {
        val dir = File(context.filesDir, "diagnostics").apply { mkdirs() }
        val file = File(dir, "obd_bcm_report.txt")
        file.writeText(content, Charsets.UTF_8)
        file
    }.onFailure {
        Log.w(TAG, "Failed saving diagnostic report: ${it.message}")
    }.getOrNull()

    private fun sendRawCmd(inp: InputStream, out: OutputStream, cmd: String, timeoutMs: Long): String {
        out.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        out.flush()
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && running) {
            if (inp.available() > 0) {
                val b = inp.read()
                if (b < 0) break
                val ch = b.toChar()
                if (ch == '>') break
                sb.append(ch)
            } else {
                Thread.sleep(15)
            }
        }
        return sb.toString()
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("\\s+".toRegex(), " ")
            .trim()
    }

    private fun sendCmd(inp: InputStream, out: OutputStream, cmd: String, timeoutMs: Long): String {
        out.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        out.flush()
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && running) {
            if (inp.available() > 0) {
                val b = inp.read()
                if (b < 0) break
                val ch = b.toChar()
                if (ch == '>') break
                sb.append(ch)
            } else {
                Thread.sleep(15)
            }
        }
        return sb.toString().replace("\\s+".toRegex(), "").uppercase()
    }

    private fun parseOneByte(resp: String, header: String): Int? = Companion.parseOneByte(resp, header)

    private fun parseRpm(resp: String): Int? = Companion.parseRpm(resp)

    private fun parseVoltage(resp: String): String? = Companion.parseVoltage(resp)

    private fun parseDtcs(resp: String): List<String> = Companion.parseDtcs(resp)

    companion object {
        private const val TAG = "ObdClient"
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        internal fun parseOneByte(resp: String, header: String): Int? {
            val idx = resp.indexOf(header)
            if (idx < 0 || idx + 6 > resp.length) return null
            return resp.substring(idx + 4, idx + 6).toIntOrNull(16)
        }

        internal fun parseRpm(resp: String): Int? {
            val idx = resp.indexOf("410C")
            if (idx < 0 || idx + 8 > resp.length) return null
            val a = resp.substring(idx + 4, idx + 6).toIntOrNull(16) ?: return null
            val b = resp.substring(idx + 6, idx + 8).toIntOrNull(16) ?: return null
            return ((a * 256) + b) / 4
        }

        internal fun parseVoltage(resp: String): String? {
            val m = Regex("([0-9]+\\.[0-9]+)").find(resp) ?: return null
            return m.groupValues[1] + "V"
        }

        internal fun parseDtcs(resp: String): List<String> {
            val idx = resp.indexOf("43")
            if (idx < 0) return emptyList()
            val hex = resp.substring(idx + 2)
            val out = mutableListOf<String>()
            var i = 0
            while (i + 4 <= hex.length) {
                val w = hex.substring(i, i + 4)
                i += 4
                if (w == "0000") continue
                val first = w[0].digitToIntOrNull(16) ?: continue
                val prefix = when (first shr 2) {
                    0 -> 'P'; 1 -> 'C'; 2 -> 'B'; else -> 'U'
                }
                val second = (first and 0x3).toString()
                out.add("$prefix$second${w.substring(1)}")
            }
            return out
        }
    }
}
