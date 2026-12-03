package app.trace.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.trace.android.ui.NotesRoute
import app.trace.android.ui.theme.TraceTheme

/**
 * The one screen Android launches from the app icon (see the LAUNCHER
 * intent-filter in AndroidManifest.xml). It does nothing but hand the
 * window over to Compose.
 */
class MainActivity : ComponentActivity() {

    // `override fun` = Java's @Override method. `Bundle?`: may be null
    // (it's null on a fresh start, non-null when Android recreates the screen).
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Draw behind the status bar and gesture bar; the screen adds its own
        // padding where needed. Android 15+ requires this for targetSdk 35+.
        enableEdgeToEdge()

        setContent {
            TraceTheme {
                NotesRoute()
            }
        }
    }
}
