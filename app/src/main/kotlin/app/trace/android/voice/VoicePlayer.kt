package app.trace.android.voice

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.trace.android.R
import java.io.File
import kotlinx.coroutines.delay

/**
 * Play / pause, a position slider and "0:12 / 0:42" for one voice note.
 *
 * Uses MediaPlayer, Android's built-in player, straight on the private file:
 * no library, and the audio never leaves the app. Other apps can't record
 * what it plays either: the manifest sets allowAudioPlaybackCapture="false".
 *
 * The player is created on the first tap on Play (opening a note to read it
 * costs nothing) and released when the note is closed.
 */
@Composable
fun VoicePlayer(file: File, durationMs: Long, modifier: Modifier = Modifier) {
    // remember(file): a different note gets a fresh player, never the old one.
    var player by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(file) { mutableStateOf(false) }
    var positionMs by remember(file) { mutableLongStateOf(0L) }
    var failed by remember(file) { mutableStateOf(!file.isFile) }

    // When this leaves the screen (note closed), free the player.
    DisposableEffect(file) {
        onDispose { player?.release() }
    }
    // Leaving the app pauses playback.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        player?.pause()
        playing = false
    }
    // While playing, move the slider 5 times a second. The effect restarts
    // whenever `playing` changes, and the loop stops when it becomes false.
    LaunchedEffect(playing) {
        while (playing) {
            positionMs = player?.currentPosition?.toLong() ?: 0L
            delay(200)
        }
    }

    fun ensurePlayer(): MediaPlayer? = player ?: try {
        MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            setDataSource(file.path)
            prepare() // a small local file: ready in milliseconds
            setOnCompletionListener {
                playing = false
                positionMs = 0
                seekTo(0)
            }
        }.also { player = it }
    } catch (e: Exception) {
        Log.e("Trace", "Can't play $file", e)
        failed = true
        null
    }

    if (failed) {
        Text(
            "The audio file of this note is missing or unreadable.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = modifier,
        )
        return
    }

    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
            val p = ensurePlayer() ?: return@IconButton
            if (playing) p.pause() else p.start()
            playing = !playing
        }) {
            Icon(
                painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = if (playing) "Pause" else "Play recording",
            )
        }
        Slider(
            value = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
            onValueChange = { fraction ->
                val target = (fraction * durationMs).toLong()
                ensurePlayer()?.seekTo(target.toInt())
                positionMs = target
            },
            modifier = Modifier.weight(1f),
        )
        Text(
            "${formatDuration(positionMs)} / ${formatDuration(durationMs)}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
