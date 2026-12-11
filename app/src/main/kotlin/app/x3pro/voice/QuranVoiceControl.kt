package app.x3pro.voice

import android.content.Context
import androidx.media3.common.Player
import app.x3pro.video.QuranPlayerHolder

/**
 * Voice control of the Quran player WITHOUT leaving the current car screen: "أوقف القرآن / التلاوة" and
 * "السورة التالية". Works on the shared [QuranPlayerHolder.player]. Main thread only (ExoPlayer rule).
 */
object QuranVoiceControl {

    /** Pauses (keeps the position, so "continue listening" resumes). Returns what to say. */
    fun stop(ctx: Context): String {
        val p = QuranPlayerHolder.player
        if (p == null || (!p.isPlaying && !p.playWhenReady)) return "لا توجد تلاوة قيد التشغيل."
        runCatching { QuranPlayerHolder.saveNow(ctx) }
        p.pause()
        return "تم إيقاف التلاوة."
    }

    fun next(ctx: Context): String {
        val p = QuranPlayerHolder.player ?: return "لا توجد تلاوة قيد التشغيل. افتح القرآن واختر سورة أولاً."
        if (!p.hasNextMediaItem()) return "هذه آخر سورة في القائمة."
        p.seekToNextMediaItem()
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
        return "السورة التالية."
    }
}
