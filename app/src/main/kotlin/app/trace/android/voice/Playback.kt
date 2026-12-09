package app.trace.android.voice

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.trace.android.errors.ErrorLog
import java.io.File
import kotlinx.coroutines.delay

/**
 * The parts of Android's MediaPlayer that [Playback] uses. An interface, so the
 * position logic can be tested on the PC with a fake player (PlaybackTest).
 */
internal interface AudioOut {
    val positionMs: Long
    fun seekTo(ms: Long)
    fun start()
    fun pause()
    fun release()
}

/**
 * Play, pause and seek in one recording (a voice note or a conversation), with
 * WHERE it is kept apart from the player itself (decision 230).
 *
 * Why apart: the MediaPlayer is let go whenever its screen goes away, and that
 * includes Trace's own lock screen covering it (the lock draws nothing of the
 * note behind it, decision 67). Before, the next player started at 0:00. Now the
 * spot ([positionMs]) and the line being played (from..to) live in this object,
 * are saved with the screen ([rememberPlayback]), and a new player continues there.
 *
 * Compose state (`by mutableStateOf`): a screen that reads [isPlaying],
 * [positionMs] or [failed] is redrawn when they change.
 */
class Playback internal constructor(
    // Opens the player; it calls `onEnd` when the recording plays to its end. May throw.
    private val open: (onEnd: () -> Unit) -> AudioOut,
    startMs: Long = 0,
    rangeFromMs: Long = NO_RANGE,
    rangeToMs: Long = NO_RANGE,
    // Whether the file is missing, asked each time (a conversation's file is only known once its note has loaded).
    private val missing: () -> Boolean = { false },
    // Told when the player can't open the file (rememberPlayback logs it; Android's Log isn't there in JVM tests).
    private val onError: (Exception) -> Unit = {},
) {
    private var out: AudioOut? = null

    var isPlaying by mutableStateOf(false)
        private set

    private var openFailed by mutableStateOf(false)

    /** The file is missing or the player couldn't read it. */
    val failed: Boolean get() = openFailed || missing()

    /** Where playback is, or where it was paused: the next ▶ continues here. */
    var positionMs by mutableLongStateOf(startMs)
        private set

    // The line being played by a line's own ▶ ([playRange]), kept through a pause
    // so that ▶ on the same line continues instead of starting the line over.
    private var rangeFrom = rangeFromMs
    private var rangeTo = rangeToMs

    /** ▶ / ⏸ of the main player bar: plays on from [positionMs], with no stop at a line's end. */
    fun toggle() {
        if (isPlaying) {
            pause()
        } else {
            clearRange()
            startAt(positionMs)
        }
    }

    /** Tapping a line in the transcript: play on from its start. */
    fun playFrom(ms: Long) {
        clearRange()
        startAt(ms)
    }

    /**
     * A line's own ▶ (the Correct box): plays [fromMs]..[toMs] and pauses by itself at [toMs].
     * Paused inside this same line (by ⏸, leaving the app or the lock screen): continues from there.
     * Otherwise (another line, or this one already played to its end): from [fromMs].
     */
    fun playRange(fromMs: Long, toMs: Long) {
        val resume = rangeFrom == fromMs && rangeTo == toMs && positionMs in fromMs until toMs
        rangeFrom = fromMs
        rangeTo = toMs
        startAt(if (resume) positionMs else fromMs)
    }

    /** Whether the line [fromMs]..[toMs] is the one playing now (its ▶ shows ⏸). */
    fun isPlayingRange(fromMs: Long, toMs: Long): Boolean = isPlaying && rangeFrom == fromMs && rangeTo == toMs

    /** The slider. Without a player yet, only remembers the spot: the next ▶ starts there. */
    fun seekTo(ms: Long) {
        clearRange()
        positionMs = ms
        out?.seekTo(ms)
    }

    /** Called about 5 times a second while playing: moves the slider, and stops at a line's end. */
    fun tick() {
        val player = out ?: return
        if (!isPlaying) return
        positionMs = player.positionMs
        if (rangeTo != NO_RANGE && positionMs >= rangeTo) pause()
    }

    fun pause() {
        val player = out
        if (player != null && isPlaying) {
            player.pause()
            positionMs = player.positionMs // the exact spot, not the last tick's (up to 0.2 s earlier)
        }
        isPlaying = false
    }

    /** Frees the player. The spot stays: the next ▶ opens a new player there. */
    fun release() {
        pause()
        out?.release()
        out = null
    }

    /** What [rememberPlayback] saves with the screen: the spot and the line. */
    internal fun saved(): LongArray = longArrayOf(positionMs, rangeFrom, rangeTo)

    private fun startAt(ms: Long) {
        val player = out ?: openPlayer() ?: return
        player.seekTo(ms) // a new player starts at 0:00; seeking also makes a paused one exact
        positionMs = ms
        if (!isPlaying) {
            player.start()
            isPlaying = true
        }
    }

    private fun openPlayer(): AudioOut? {
        if (failed) return null
        return try {
            open(::onEnd).also { out = it }
        } catch (e: Exception) {
            onError(e)
            openFailed = true
            null
        }
    }

    /** Played to the end of the recording: the next ▶ starts from the beginning. */
    private fun onEnd() {
        isPlaying = false
        positionMs = 0
        clearRange()
    }

    private fun clearRange() {
        rangeFrom = NO_RANGE
        rangeTo = NO_RANGE
    }

    internal companion object {
        const val NO_RANGE = -1L

        /** The opposite of [saved]. */
        fun restore(saved: LongArray, open: (onEnd: () -> Unit) -> AudioOut, missing: () -> Boolean = { false }, onError: (Exception) -> Unit = {}) =
            Playback(open, startMs = saved[0], rangeFromMs = saved[1], rangeToMs = saved[2], missing = missing, onError = onError)
    }
}

/**
 * A [Playback] for [file], kept for as long as its screen shows it, under [key]:
 * - The spot is saved (rememberSaveable): it survives Trace's lock screen, rotation,
 *   and Android closing the app in the background.
 * - The player is freed when the screen goes away, and paused when you leave the app.
 * - While it plays, the phone's screen stays on (like recording does, VoiceCapture.kt):
 *   you listen while correcting a line, and the screen timeout would otherwise lock the
 *   phone mid-line. It goes back to normal as soon as playback pauses or ends.
 *
 * Playback with the screen off isn't offered: that needs a media service with a
 * notification (decision 233).
 */
@Composable
fun rememberPlayback(file: File?, key: Any? = file?.path): Playback {
    // The file as of the latest redraw, read when ▶ opens the player. [key], not the file, decides when a fresh
    // Playback is needed: a conversation's file is null until its note has loaded, and if that change started
    // over, the spot saved before the lock screen would be thrown away right after being restored.
    val currentFile by rememberUpdatedState(file)
    val isMissing by rememberUpdatedState(remember(file) { file?.isFile != true }) // checked on disk once per file
    val open: (onEnd: () -> Unit) -> AudioOut = { onEnd -> MediaPlayerOut(checkNotNull(currentFile), onEnd) }
    val missing = { isMissing }
    val onError: (Exception) -> Unit = { e ->
        Log.e("Trace", "Can't play $currentFile", e)
        ErrorLog.caught(ErrorLog.Feature.PLAYBACK, e)
    }
    val saver = Saver<Playback, LongArray>(
        save = { it.saved() },
        restore = { Playback.restore(it, open, missing, onError) },
    )
    // Another key (another recording) gets a fresh Playback at 0:00.
    val playback = rememberSaveable(key, saver = saver) { Playback(open, missing = missing, onError = onError) }

    // Children's onDispose runs before the lock screen's state holder saves, so the spot saved is the paused one.
    DisposableEffect(playback) { onDispose { playback.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback.pause() }

    val playing = playback.isPlaying
    // Restarts whenever `playing` changes; the loop ends when playback stops.
    LaunchedEffect(playback, playing) {
        while (playback.isPlaying) {
            playback.tick()
            delay(200)
        }
    }

    val view = LocalView.current
    DisposableEffect(view, playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }
    return playback
}

/**
 * [AudioOut] on Android's MediaPlayer, straight on the app's private file. Other apps can't
 * capture what it plays: the manifest sets allowAudioPlaybackCapture="false" (DECISIONS.md #36).
 */
private class MediaPlayerOut(file: File, onEnd: () -> Unit) : AudioOut {
    private val player = MediaPlayer()

    init {
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            player.setDataSource(file.path)
            player.prepare() // a local file: ready in milliseconds
            player.setOnCompletionListener { onEnd() }
        } catch (e: Exception) {
            player.release() // don't leak the native player when the file can't be read
            throw e
        }
    }

    override val positionMs: Long get() = player.currentPosition.toLong()

    // SEEK_CLOSEST: exactly there (WAV seeks are cheap), not the nearest "sync point".
    override fun seekTo(ms: Long) = player.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
    override fun start() = player.start()
    override fun pause() = player.pause()
    override fun release() = player.release()
}
