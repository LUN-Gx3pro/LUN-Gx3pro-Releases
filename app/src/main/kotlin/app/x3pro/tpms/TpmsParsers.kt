package app.x3pro.tpms

import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.os.ParcelUuid
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * مفككات حزم إعلان BLE لعائلات الحساسات الخارجية الشائعة.
 *
 * صيغ الحزم موثقة من مشروع TPMS-advanced مفتوح المصدر (Apache-2.0):
 * https://github.com/VincentMasselis/TPMS-advanced
 * انظر ملف NOTICE.md المرافق.
 *
 * كل مفكك يعيد null إن لم تكن الحزمة منه، ولا يرمي استثناء أبداً:
 * حزمة غريبة في الهواء يجب ألا توقف المسح.
 */
object TpmsParsers {

    val SERVICE_UUIDS: List<ParcelUuid> = listOf(
        ParcelUuid(UUID.fromString("000027a5-0000-1000-8000-00805f9b34fb")), // Pecham BR
        ParcelUuid(UUID.fromString("0000fbb0-0000-1000-8000-00805f9b34fb")), // Sysgration / LYTPMS
        ParcelUuid(UUID.fromString("0000a827-0000-1000-8000-00805f9b34fb"))  // Bekubee HRTPMS
    )

    fun parse(result: ScanResult, nowMs: Long = System.currentTimeMillis()): TpmsReading? =
        runCatching {
            parsePecham(result, nowMs)
                ?: parseSysgration(result, nowMs)
                ?: parseBekubee(result, nowMs)
                ?: parseWicarlink(result, nowMs)
        }.getOrNull()

    private fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF

    private fun plausible(pressureKpa: Float, temperatureC: Float): Boolean =
        pressureKpa in 0f..900f && temperatureC in -40f..125f

    // ---------------------------------------------------------------- Pecham
    // الاسم "BR"، الخدمة 0x27A5. البيانات المفيدة في البايتات 10..16 من الإعلان:
    // [10]=؟ [11]=بطارية×10 فولت [12]=حرارة °C [13..14]=ضغط: ((v-145)/10) psi
    private fun parsePecham(result: ScanResult, nowMs: Long): TpmsReading? {
        val record = result.scanRecord ?: return null
        if (record.deviceName != "BR") return null
        val bytes = record.bytes
        if (bytes.size < 17 || !PechamCrc.isValid(bytes)) return null
        val batteryVolts = bytes.u8(11) / 10f
        val temperatureC = bytes.u8(12).toFloat()
        val pressurePsi = ((((bytes.u8(13) shl 8) or bytes.u8(14)) - 145) / 10).toFloat()
        val pressureKpa = pressurePsi / 0.1450377f
        if (!plausible(pressureKpa, temperatureC)) return null
        return TpmsReading(
            sensorId = result.device.address,
            family = SensorFamily.PECHAM_BR,
            pressureKpa = pressureKpa,
            temperatureC = temperatureC,
            batteryVolts = batteryVolts,
            batteryPercent = null,
            sensorAlarm = batteryVolts < 2.6f,
            suggestedWheel = null,
            rssi = result.rssi,
            timestampMs = nowMs
        )
    }

    // ------------------------------------------------------------ Sysgration
    // بيانات المصنّع: [0]=موضع 0x80..0x83 [1..2]=EA CA [3..5]=معرّف
    // [6..9]=ضغط Pa (little-endian) [10..13]=حرارة×100 [14]=بطارية % [15]=إنذار
    private fun parseSysgration(result: ScanResult, nowMs: Long): TpmsReading? {
        val data = result.scanRecord?.manufacturerSpecificData
            ?.takeIf { it.size() > 0 }?.valueAt(0) ?: return null
        if (data.size < 16) return null
        if (data.u8(1) != 0xEA || data.u8(2) != 0xCA) return null
        val wheel = when (data.u8(0)) {
            0x80 -> Wheel.FRONT_LEFT
            0x81 -> Wheel.FRONT_RIGHT
            0x82 -> Wheel.REAR_LEFT
            0x83 -> Wheel.REAR_RIGHT
            else -> return null
        }
        val pressureKpa = ByteBuffer.wrap(data.copyOfRange(6, 10))
            .order(ByteOrder.LITTLE_ENDIAN).int / 1000f
        val temperatureC = ByteBuffer.wrap(data.copyOfRange(10, 14))
            .order(ByteOrder.LITTLE_ENDIAN).int / 100f
        if (!plausible(pressureKpa, temperatureC)) return null
        val id = (data.u8(3)) or (data.u8(4) shl 8) or (data.u8(5) shl 16)
        return TpmsReading(
            sensorId = "SYS-%06X".format(id),
            family = SensorFamily.SYSGRATION,
            pressureKpa = pressureKpa,
            temperatureC = temperatureC,
            batteryVolts = null,
            batteryPercent = data.u8(14).coerceIn(0, 100),
            sensorAlarm = data.u8(15) == 0x01,
            suggestedWheel = wheel,
            rssi = result.rssi,
            timestampMs = nowMs
        )
    }

    // --------------------------------------------------------------- Bekubee
    // الاسم "TPMS"، الخدمة 0xA827. بيانات المصنّع بعد معرّف الشركة:
    // [0]=بطارية: v×0.01+1.22 فولت [1]=حرارة-50 [2..3]=ضغط kPa+100 [4..6]=معرّف
    private fun parseBekubee(result: ScanResult, nowMs: Long): TpmsReading? {
        val record = result.scanRecord ?: return null
        if (record.deviceName != "TPMS") return null
        val data = record.manufacturerSpecificData
            ?.takeIf { it.size() > 0 }?.valueAt(0) ?: return null
        if (data.size < 9) return null
        val batteryVolts = data.u8(0) * 0.01f + 1.22f
        val temperatureC = (data.u8(1) - 50).toFloat()
        val pressureKpa = (((data.u8(2) shl 8) or data.u8(3)) - 100).toFloat()
        if (!plausible(pressureKpa, temperatureC)) return null
        val id = data.u8(4) or (data.u8(5) shl 8) or (data.u8(6) shl 16)
        return TpmsReading(
            sensorId = "BEK-%06X".format(id),
            family = SensorFamily.BEKUBEE_HRTPMS,
            pressureKpa = pressureKpa,
            temperatureC = temperatureC,
            batteryVolts = batteryVolts,
            batteryPercent = null,
            sensorAlarm = batteryVolts <= 2.1f,
            suggestedWheel = null,
            rssi = result.rssi,
            timestampMs = nowMs
        )
    }

    // ------------------------------------------------------------- Wicarlink
    // LYTPMS، الخدمة 0xFBB0، أعلام إعلان 0x06، CRC-16/XMODEM على مقطعين.
    // [11]=بطارية [12]=ضغط خام×3.144 kPa (+256 إن كان [17]=1) [13]=حرارة-55 [23..25]=معرّف
    private fun parseWicarlink(result: ScanResult, nowMs: Long): TpmsReading? {
        val record = result.scanRecord ?: return null
        if (record.advertiseFlags != 0x06) return null
        val bytes = record.bytes
        if (bytes.size < 26 || !WicarlinkCrc.isValid(bytes)) return null
        val batteryVolts = bytes.u8(11) * 0.01f + 1.22f
        val rawPressure = bytes.u8(12) + if (bytes.u8(17) == 1) 256 else 0
        val pressureKpa = rawPressure * 3.144f
        val temperatureC = (bytes.u8(13) - 55).toFloat()
        if (!plausible(pressureKpa, temperatureC)) return null
        val id = bytes.u8(23) or (bytes.u8(24) shl 8) or (bytes.u8(25) shl 16)
        return TpmsReading(
            sensorId = "LY-%06X".format(id),
            family = SensorFamily.WICARLINK_LYTPMS,
            pressureKpa = pressureKpa,
            temperatureC = temperatureC,
            batteryVolts = batteryVolts,
            batteryPercent = null,
            sensorAlarm = batteryVolts <= 2.1f,
            suggestedWheel = null,
            rssi = result.rssi,
            timestampMs = nowMs
        )
    }

    private object WicarlinkCrc {
        fun isValid(bytes: ByteArray): Boolean {
            val buf = ByteArray(14)
            bytes.copyInto(buf, 0, 9, 16)
            bytes.copyInto(buf, 7, 19, 26)
            val expected = (((bytes[16].toInt() and 0xFF) shl 8) or
                (bytes[18].toInt() and 0xFF)) - bytes[17]
            return crc16Xmodem(buf) == expected
        }

        private fun crc16Xmodem(bytes: ByteArray): Int {
            var crc = 0
            for (byte in bytes) {
                crc = crc xor ((byte.toInt() and 0xFF) shl 8)
                repeat(8) {
                    crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                }
            }
            return crc and 0xFFFF
        }
    }

    /** CRC عائلة Pecham كما وثّقه مشروع TPMS-advanced (Apache-2.0). */
    private object PechamCrc {
        fun isValid(bytes: ByteArray): Boolean {
            if (bytes.size < 17) return false
            val crc = calculate(bytes, length = 15)
            return HI[(crc shr 8) and 0xFF] == (bytes[15].toInt() and 0xFF) &&
                LO[crc and 0xFF] == (bytes[16].toInt() and 0xFF)
        }

        private fun calculate(data: ByteArray, length: Int): Int {
            var crcValue = 0xFFFF
            for (index in 0 until minOf(length, data.size)) {
                val currentByte = data[index].toInt()
                var crcTemp = crcValue
                for (bitIndex in 0..7) {
                    val dataBit = (currentByte shr (7 - bitIndex)) and 1 == 1
                    val crcMsb = (crcTemp shr 15) and 1 == 1
                    val shifted = crcTemp shl 1
                    crcTemp = if (dataBit xor crcMsb) shifted xor 32773 else shifted
                }
                crcValue = crcTemp
            }
            return crcValue and 0xFFFF
        }

        private val HI = intArrayOf(
        141, 113, 167, 0, 213, 118, 54, 182, 108, 126, 94, 241, 86, 91, 133, 181,
        184, 164, 1, 197, 53, 236, 166, 10, 234, 107, 117, 166, 79, 150, 82, 199,
        183, 43, 153, 172, 213, 220, 190, 66, 39, 227, 149, 234, 184, 206, 181, 163,
        150, 132, 114, 127, 64, 111, 146, 178, 138, 171, 148, 54, 45, 111, 176, 123,
        38, 190, 146, 134, 224, 133, 192, 66, 22, 181, 216, 234, 109, 245, 218, 148,
        117, 249, 43, 151, 15, 23, 85, 97, 162, 89, 64, 94, 47, 180, 116, 137,
        115, 15, 215, 15, 215, 238, 56, 36, 87, 75, 199, 225, 47, 231, 131, 144,
        228, 173, 182, 6, 156, 77, 127, 151, 191, 52, 48, 26, 48, 232, 192, 241,
        208, 176, 168, 69, 53, 219, 31, 169, 91, 193, 70, 158, 106, 212, 15, 8,
        119, 172, 100, 228, 99, 227, 212, 62, 8, 105, 140, 205, 46, 248, 247, 122,
        248, 101, 26, 149, 166, 77, 122, 239, 111, 121, 40, 18, 237, 44, 148, 58,
        27, 144, 141, 184, 124, 231, 9, 154, 212, 132, 97, 99, 178, 28, 237, 196,
        92, 223, 10, 231, 1, 53, 87, 179, 3, 129, 52, 97, 6, 250, 6, 173,
        45, 230, 83, 154, 111, 150, 25, 48, 164, 192, 73, 24, 171, 104, 146, 206,
        94, 169, 2, 177, 54, 20, 211, 170, 204, 7, 173, 120, 5, 172, 199, 21,
        127, 164, 223, 10, 224, 8, 76, 203, 163, 76, 99, 32, 141, 192, 154, 59,
        )
        private val LO = intArrayOf(
        32, 192, 193, 17, 195, 3, 2, 194, 198, 126, 127, 191, 125, 189, 188, 124,
        204, 12, 13, 205, 15, 207, 206, 14, 10, 202, 203, 11, 201, 9, 8, 200,
        156, 92, 93, 157, 95, 159, 158, 94, 90, 154, 155, 91, 153, 89, 88, 152,
        216, 24, 25, 217, 27, 219, 218, 26, 30, 222, 223, 31, 221, 29, 28, 220,
        20, 212, 213, 21, 215, 23, 22, 214, 210, 18, 19, 211, 17, 209, 208, 16,
        240, 48, 49, 241, 51, 243, 242, 50, 54, 246, 247, 55, 245, 53, 52, 244,
        60, 252, 253, 61, 255, 63, 62, 254, 250, 58, 59, 251, 57, 249, 248, 56,
        40, 232, 233, 41, 235, 43, 42, 234, 238, 46, 47, 239, 45, 237, 236, 44,
        228, 36, 37, 229, 39, 231, 230, 38, 34, 226, 227, 35, 225, 33, 32, 224,
        136, 72, 73, 137, 75, 139, 138, 74, 78, 142, 143, 79, 141, 77, 76, 140,
        160, 96, 97, 161, 99, 163, 162, 98, 102, 166, 167, 103, 165, 101, 100, 164,
        108, 172, 173, 109, 175, 111, 110, 174, 170, 106, 107, 171, 105, 169, 168, 104,
        120, 184, 185, 121, 187, 123, 122, 186, 190, 126, 127, 198, 6, 7, 199, 5,
        180, 116, 117, 181, 119, 183, 182, 118, 114, 178, 179, 115, 177, 113, 112, 176,
        80, 144, 147, 81, 147, 83, 82, 146, 150, 86, 87, 151, 85, 149, 148, 84,
        68, 132, 133, 69, 135, 71, 70, 134, 130, 66, 67, 131, 65, 129, 128, 64,
        )
    }
}
