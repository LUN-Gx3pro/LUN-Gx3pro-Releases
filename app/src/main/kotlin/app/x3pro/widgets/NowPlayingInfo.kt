package app.x3pro.widgets

import android.content.Context
import android.media.AudioManager
import android.media.session.MediaController
import android.os.SystemClock
import android.view.KeyEvent

/**
 * The phone's current media session, as last reported by
 * [MediaListenerService]. A plain volatile holder (same pattern as
 * `CarScreenInfo`/`ConnectionStateHolder`) rather than anything
 * Lifecycle-aware -- the car home screen just polls it on a timer.
 */
object NowPlayingInfo {
    @Volatile var title: String? = null
        private set
    @Volatile var artist: String? = null
        private set
    @Volatile var isPlaying: Boolean = false
        private set
    @Volatile var packageName: String? = null
        private set
    @Volatile private var controller: MediaController? = null

    fun update(title: String?, artist: String?, isPlaying: Boolean, pkg: String? = null) {
        this.title = title
        this.artist = artist
        this.isPlaying = isPlaying
        if (pkg != null) this.packageName = pkg
    }

    fun attachController(ctrl: MediaController?) {
        controller = ctrl
        packageName = ctrl?.packageName
    }

    fun clear() {
        title = null
        artist = null
        isPlaying = false
        packageName = null
        controller = null
    }

    fun hasExternalSession(): Boolean = !title.isNullOrBlank()

    fun togglePlayPause(context: Context) {
        val c = controller
        if (c != null) {
            if (isPlaying) c.transportControls.pause() else c.transportControls.play()
            return
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    fun nextTrack(context: Context) {
        val c = controller
        if (c != null) {
            c.transportControls.skipToNext()
            return
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun prevTrack(context: Context) {
        val c = controller
        if (c != null) {
            c.transportControls.skipToPrevious()
            return
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun stopPlayback(context: Context) {
        val c = controller
        if (c != null) {
            c.transportControls.pause()
            return
        }
        sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
    }

    private fun sendMediaKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    /** Null when nothing's playing/paused with known metadata. */
    fun summary(): String? {
        val t = title ?: return null
        return if (artist != null) "$t — $artist" else t
    }
}
