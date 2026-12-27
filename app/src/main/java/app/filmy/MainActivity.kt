package app.filmy

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import app.filmy.ui.Idle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.filmy.ui.FilmyRoot
import app.filmy.player.MediaKeys
import app.filmy.ui.FilmyTheme

class MainActivity : ComponentActivity() {
    // Play/pause, fast-forward and rewind are taken here, before anything on screen sees them.
    // Before even those: a press that only wakes the TV's screensaver goes no further.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = Idle.key(event) || MediaKeys.dispatch(event) || super.dispatchKeyEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = Idle.touch(event) || super.dispatchTouchEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            FilmyTheme {
                FilmyRoot()
            }
        }
    }
}
