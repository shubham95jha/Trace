package app.trace.android.lock

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import app.trace.android.ui.theme.PersonPolygon
import app.trace.android.ui.theme.ShapedIcon
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.ui.theme.TraceTheme

/**
 * Use instead of `setContent { }` in every Trace screen that isn't
 * [LockExempt]: draws [content] only while Trace is unlocked, and the lock
 * screen otherwise. The theme is included.
 *
 * An extension function: called as `setLockedContent { ... }` inside an activity.
 */
fun ComponentActivity.setLockedContent(content: @Composable () -> Unit) {
    val lock = (application as TraceApplication).appLock
    lock.markGated(this)
    setContent {
        TraceTheme {
            LockGate(lock, content)
        }
    }
}

/**
 * While locked, [content] is not composed at all: no notes are read from the
 * database for the screen, nothing is laid out behind the lock screen.
 *
 * rememberSaveableStateHolder: when the lock comes down over an open screen,
 * that screen's remembered state (which note is open, the text you were
 * typing) is kept in memory and handed back after unlocking, so you continue
 * where you were. ViewModels survive anyway: they belong to the activity.
 */
@Composable
private fun LockGate(lock: AppLock, content: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    if (lock.showLock) {
        LockScreen(lock)
    } else {
        holder.SaveableStateProvider("unlocked") { content() }
    }
}

@Composable
private fun LockScreen(lock: AppLock) {
    val activity = LocalContext.current as Activity
    // Each time this screen comes to the front: open the prompt by itself
    // (only once per arrival; see LockPolicy.takeAutoPrompt).
    LifecycleResumeEffect(lock) {
        lock.autoPrompt(activity)
        onPauseOrDispose { } // nothing to undo when the screen pauses
    }

    // Surface: fills the window with the theme's background colour.
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The new look (decision 619 keeps the lock's logic as it was): the lock in a big cookie shape,
            // a bold line, and a big Unlock button that squares off when pressed.
            ShapedIcon(
                R.drawable.ic_lock,
                PersonPolygon,
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer,
                size = 112.dp,
            )
            Spacer(Modifier.height(24.dp))
            Text(
                "${stringResource(R.string.app_name)} is locked",
                style = MaterialTheme.typography.headlineMediumEmphasized,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = { lock.authenticate(activity) },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 200.dp),
            ) { Text("Unlock", style = MaterialTheme.typography.titleMedium) }
            lock.errorMessage?.let { message ->
                Spacer(Modifier.height(16.dp))
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
