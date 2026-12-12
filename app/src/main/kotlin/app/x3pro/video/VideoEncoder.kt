package app.x3pro.video

import android.view.Surface

/** Shape [CarVideoEncoder] (hardware MediaCodec) implements. */
interface VideoEncoder {
    val width: Int
    val height: Int
    val inputSurface: Surface
    fun start()
    fun requestKeyFrame()
    /**
     * Change the encoder's target bitrate while it's running, without a
     * teardown (which would stomp the surface the display is drawing into).
     * Used to give full-motion content (YouTube) more bits than the
     * static home screen needs.
     */
    fun setTargetBitrate(bitRate: Int)
    fun release()
}
