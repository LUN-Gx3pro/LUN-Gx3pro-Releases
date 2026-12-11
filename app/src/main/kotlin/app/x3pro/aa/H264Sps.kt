package app.x3pro.aa

/**
 * Minimal H.264 sequence-parameter-set (SPS) editing, for sending Android
 * Auto's own video straight to the car ("direct video") instead of decoding
 * and re-encoding it.
 *
 * AA only renders 16:9-family frames (e.g. 1920x1080) and, when asked for a
 * margin, draws its UI in a centred sub-region and fills the rest with black
 * (see AaCarPresentation). The car wants exactly its own panel size (e.g.
 * 1920x720). The SPS's standard `frame_cropping` fields tell any conforming
 * decoder to output only part of the coded picture -- so rewriting just
 * those fields makes the car's decoder drop AA's black margin itself, with
 * the picture data left untouched.
 *
 * Field layout follows ITU-T H.264 section 7.3.2.1.1 (seq_parameter_set_data)
 * and 7.4.2.1.1 (CropUnitX/CropUnitY). Everything after the cropping fields
 * (VUI etc.) is copied bit for bit.
 */
object H264Sps {

    data class Info(
        val profileIdc: Int,
        val levelIdc: Int,
        /** Picture size after the SPS's own cropping, in pixels. */
        val width: Int,
        val height: Int,
    )

    /** True if [annexB] contains a NAL unit of [type] (5 = IDR slice, 7 = SPS, 8 = PPS). */
    fun hasNal(annexB: ByteArray, type: Int): Boolean = nalRanges(annexB).any { (s, _) -> (annexB[s].toInt() and 0x1F) == type }

    /** True if [annexB] contains an SPS NAL unit (type 7). */
    fun containsSps(annexB: ByteArray): Boolean = hasNal(annexB, 7)

    /** Info of the first SPS in [annexB], or null if there is none / it can't be parsed. */
    fun info(annexB: ByteArray): Info? {
        val (s, e) = nalRanges(annexB).firstOrNull { (s, _) -> (annexB[s].toInt() and 0x1F) == 7 } ?: return null
        return runCatching { parse(unescape(annexB, s + 1, e)).info }.getOrNull()
    }

    /**
     * Returns [annexB] with every SPS rewritten so the decoded picture loses
     * [left]/[right]/[top]/[bottom] more pixels (on top of any cropping the
     * SPS already had). Values are rounded down to the stream's crop unit
     * (2 px for normal 4:2:0 video). Other NAL units are copied unchanged.
     * Returns [annexB] itself if it has no SPS or an SPS can't be parsed.
     */
    fun addCrop(annexB: ByteArray, left: Int, right: Int, top: Int, bottom: Int): ByteArray {
        val ranges = nalRanges(annexB)
        if (ranges.none { (s, _) -> (annexB[s].toInt() and 0x1F) == 7 }) return annexB
        val out = java.io.ByteArrayOutputStream(annexB.size + 16)
        for ((s, e) in ranges) {
            out.write(START_CODE)
            if ((annexB[s].toInt() and 0x1F) == 7) {
                val rewritten = runCatching { rewrite(unescape(annexB, s + 1, e), left, right, top, bottom) }.getOrNull()
                    ?: return annexB
                out.write(annexB[s].toInt())
                out.write(escape(rewritten))
            } else {
                out.write(annexB, s, e - s)
            }
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------

    private val START_CODE = byteArrayOf(0, 0, 0, 1)

    /** [start, end) of each NAL unit's bytes (header byte included, start code excluded). */
    internal fun nalRanges(b: ByteArray): List<Pair<Int, Int>> {
        val starts = mutableListOf<Int>() // index of the first byte after a start code
        var i = 0
        while (i + 2 < b.size) {
            if (b[i] == 0.toByte() && b[i + 1] == 0.toByte() && b[i + 2] == 1.toByte()) {
                starts += i + 3
                i += 3
            } else {
                i++
            }
        }
        return starts.mapIndexedNotNull { n, s ->
            var e = if (n + 1 < starts.size) starts[n + 1] - 3 else b.size
            // A 4-byte start code's leading zero belongs to the next start code, not this NAL.
            while (n + 1 < starts.size && e > s && b[e - 1] == 0.toByte()) e--
            if (e > s) s to e else null
        }
    }

    /** NAL payload [from, to) with emulation-prevention bytes (00 00 03) removed. */
    private fun unescape(b: ByteArray, from: Int, to: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(to - from)
        var zeros = 0
        for (i in from until to) {
            val v = b[i].toInt() and 0xFF
            if (zeros >= 2 && v == 3) { zeros = 0; continue }
            out.write(v)
            zeros = if (v == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    /** Inverse of [unescape]. */
    private fun escape(rbsp: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(rbsp.size + 8)
        var zeros = 0
        for (byte in rbsp) {
            val v = byte.toInt() and 0xFF
            if (zeros >= 2 && v <= 3) { out.write(3); zeros = 0 }
            out.write(v)
            zeros = if (v == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private class Parsed(
        val info: Info,
        /** Bit offset of frame_cropping_flag. */
        val cropFlagAt: Int,
        /** Bit offset just after the cropping fields. */
        val afterCropAt: Int,
        val crop: IntArray, // left, right, top, bottom in crop units
        val unitX: Int,
        val unitY: Int,
    )

    private fun parse(rbsp: ByteArray): Parsed {
        val r = BitReader(rbsp)
        val profile = r.u(8)
        r.u(8) // constraint flags + reserved
        val level = r.u(8)
        r.ue() // seq_parameter_set_id
        var chroma = 1
        if (profile in HIGH_PROFILES) {
            chroma = r.ue()
            if (chroma == 3) r.u(1) // separate_colour_plane_flag
            r.ue(); r.ue() // bit_depth_luma/chroma_minus8
            r.u(1) // qpprime_y_zero_transform_bypass_flag
            if (r.u(1) == 1) { // seq_scaling_matrix_present_flag
                repeat(if (chroma != 3) 8 else 12) { i -> if (r.u(1) == 1) skipScalingList(r, if (i < 6) 16 else 64) }
            }
        }
        r.ue() // log2_max_frame_num_minus4
        when (r.ue()) { // pic_order_cnt_type
            0 -> r.ue()
            1 -> {
                r.u(1); r.se(); r.se()
                repeat(r.ue()) { r.se() }
            }
        }
        r.ue() // max_num_ref_frames
        r.u(1) // gaps_in_frame_num_value_allowed_flag
        val widthMbs = r.ue() + 1
        val heightMapUnits = r.ue() + 1
        val frameMbsOnly = r.u(1)
        if (frameMbsOnly == 0) r.u(1) // mb_adaptive_frame_field_flag
        r.u(1) // direct_8x8_inference_flag
        val cropFlagAt = r.pos
        val crop = IntArray(4)
        if (r.u(1) == 1) for (k in 0..3) crop[k] = r.ue()
        val afterCropAt = r.pos
        val subW = if (chroma == 1 || chroma == 2) 2 else 1
        val subH = if (chroma == 1) 2 else 1
        val unitX = if (chroma == 0) 1 else subW
        val unitY = (if (chroma == 0) 1 else subH) * (2 - frameMbsOnly)
        val w = widthMbs * 16 - unitX * (crop[0] + crop[1])
        val h = heightMapUnits * 16 * (2 - frameMbsOnly) - unitY * (crop[2] + crop[3])
        return Parsed(Info(profile, level, w, h), cropFlagAt, afterCropAt, crop, unitX, unitY)
    }

    private fun rewrite(rbsp: ByteArray, left: Int, right: Int, top: Int, bottom: Int): ByteArray {
        val p = parse(rbsp)
        val c = intArrayOf(
            p.crop[0] + left / p.unitX,
            p.crop[1] + right / p.unitX,
            p.crop[2] + top / p.unitY,
            p.crop[3] + bottom / p.unitY,
        )
        val stopBit = lastSetBit(rbsp)
        require(stopBit >= p.afterCropAt) { "no rbsp_stop_one_bit after the cropping fields" }
        val w = BitWriter()
        val r = BitReader(rbsp)
        repeat(p.cropFlagAt) { w.bit(r.u(1)) }
        if (c.all { it == 0 }) {
            w.bit(0)
        } else {
            w.bit(1)
            c.forEach { w.ue(it) }
        }
        r.pos = p.afterCropAt
        while (r.pos < stopBit) w.bit(r.u(1)) // VUI and anything else, verbatim
        w.bit(1) // rbsp_stop_one_bit
        return w.toByteArray() // zero-padded to a byte boundary
    }

    private fun skipScalingList(r: BitReader, size: Int) {
        var last = 8
        var next = 8
        repeat(size) {
            if (next != 0) next = (last + r.se() + 256) % 256
            last = if (next == 0) last else next
        }
    }

    private fun lastSetBit(b: ByteArray): Int {
        for (i in b.indices.reversed()) {
            val v = b[i].toInt() and 0xFF
            if (v != 0) return i * 8 + (7 - Integer.numberOfTrailingZeros(v))
        }
        return -1
    }

    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

    private class BitReader(private val b: ByteArray) {
        var pos = 0
        fun u(n: Int): Int {
            var v = 0
            repeat(n) {
                require(pos < b.size * 8) { "SPS truncated" }
                v = (v shl 1) or ((b[pos ushr 3].toInt() ushr (7 - (pos and 7))) and 1)
                pos++
            }
            return v
        }
        fun ue(): Int {
            var zeros = 0
            while (u(1) == 0) { zeros++; require(zeros < 32) { "bad exp-Golomb code" } }
            return ((1 shl zeros) - 1) + u(zeros)
        }
        fun se(): Int {
            val k = ue()
            return if (k and 1 == 1) (k + 1) / 2 else -(k / 2)
        }
    }

    private class BitWriter {
        private val out = java.io.ByteArrayOutputStream()
        private var cur = 0
        private var n = 0
        fun bit(v: Int) {
            cur = (cur shl 1) or (v and 1)
            if (++n == 8) { out.write(cur); cur = 0; n = 0 }
        }
        fun ue(v: Int) {
            val x = v + 1
            val bits = 32 - Integer.numberOfLeadingZeros(x)
            repeat(bits - 1) { bit(0) }
            for (i in bits - 1 downTo 0) bit((x ushr i) and 1)
        }
        fun toByteArray(): ByteArray {
            if (n > 0) { out.write(cur shl (8 - n)); cur = 0; n = 0 }
            return out.toByteArray()
        }
    }
}
