package app.trace.android.voice

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.trace.android.R
import java.io.File

/**
 * Play / pause, a position slider and "0:12 / 0:42" for one voice note.
 *
 * Uses MediaPlayer, Android's built-in player, straight on the private file:
 * no library, and the audio never leaves the app. Other apps can't record
 * what it plays either: the manifest sets allowAudioPlaybackCapture="false".
 *
 * The player is created on the first tap on Play (opening a note to read it
 * costs nothing) and released when the note is closed. Where you paused is
 * kept, also through Trace's lock screen (Playback.kt, decision 230).
 */
@Composable
fun VoicePlayer(file: File, durationMs: Long, modifier: Modifier = Modifier) {
    val playback = rememberPlayback(file)

    if (playback.failed) {
        Text(
            "The audio file of this note is missing or unreadable.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = modifier,
        )
        return
    }

    val playing = playback.isPlaying
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = playback::toggle) {
            Icon(
                painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = if (playing) "Pause" else "Play recording",
            )
        }
        Slider(
            value = if (durationMs > 0) (playback.positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
            onValueChange = { fraction -> playback.seekTo((fraction * durationMs).toLong()) },
            modifier = Modifier.weight(1f),
        )
        Text(
            "${formatDuration(playback.positionMs)} / ${formatDuration(durationMs)}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
