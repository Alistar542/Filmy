package app.filmy.player

import android.view.KeyEvent

/** The remote's playback keys arrive at the activity, which passes them to whichever player asked for them. */
object MediaKeys {
    private val codes = setOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)

    /** Returns true if it used the key. */
    var handler: ((KeyEvent) -> Boolean)? = null

    fun dispatch(event: KeyEvent): Boolean = event.keyCode in codes && handler?.invoke(event) == true
}
