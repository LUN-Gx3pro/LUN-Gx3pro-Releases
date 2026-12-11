package app.x3pro.aa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class H264SpsTest {

    // Real SPS/PPS from x264 (ffmpeg testsrc2): 1920x1080 Baseline (coded
    // 1920x1088, already cropped 8 px at the bottom) and 1280x720 High with VUI.
    private val base1080Sps = hex("6742c028d900780227e5c044000003000400000300f03c60c920")
    private val base1080Pps = hex("68cb83cb20")
    private val high720Sps = hex("6764001facd9405005bb0110000003001000000303c0f1831960")

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun annexB(vararg nals: ByteArray) = nals.fold(ByteArray(0)) { acc, n -> acc + byteArrayOf(0, 0, 0, 1) + n }

    @Test
    fun readsSizeOfRealSps() {
        assertEquals(1920 to 1080, H264Sps.info(annexB(base1080Sps))!!.let { it.width to it.height })
        val high = H264Sps.info(annexB(high720Sps))!!
        assertEquals(100, high.profileIdc)
        assertEquals(1280 to 720, high.width to high.height)
    }

    @Test
    fun cropsAaHeightMarginToCarPanel() {
        // AA 1920x1080 with a 360 px height margin -> the 1920x720 car panel.
        val out = H264Sps.addCrop(annexB(base1080Sps, base1080Pps), 0, 0, 180, 180)
        val info = H264Sps.info(out)!!
        assertEquals(1920 to 720, info.width to info.height)
        assertEquals(66, info.profileIdc)
        // PPS untouched, still after the SPS.
        val pps = H264Sps.nalRanges(out).last().let { (s, e) -> out.copyOfRange(s, e) }
        assertArrayEquals(base1080Pps, pps)
    }

    @Test
    fun cropsHighProfileWithVui() {
        val out = H264Sps.addCrop(annexB(high720Sps), 0, 0, 120, 120)
        val info = H264Sps.info(out)!!
        assertEquals(1280 to 480, info.width to info.height)
        assertEquals(100, info.profileIdc)
    }

    @Test
    fun zeroCropKeepsTheSameSize() {
        val out = H264Sps.addCrop(annexB(high720Sps), 0, 0, 0, 0)
        assertEquals(1280 to 720, H264Sps.info(out)!!.let { it.width to it.height })
    }

    @Test
    fun leavesStreamsWithoutSpsAlone() {
        val frame = annexB(base1080Pps, hex("65888400"))
        assertTrue(H264Sps.addCrop(frame, 0, 0, 180, 180) === frame)
    }
}
