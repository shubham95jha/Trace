package app.trace.android.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Playback's memory of where you were (decision 230), with a fake player in place of MediaPlayer.
 * "Lock screen" below = the screen's player is released and a new Playback is made from what was saved,
 * which is what happens when Trace's lock screen covers the conversation and you unlock again.
 */
class PlaybackTest {

    /** A pretend MediaPlayer: [positionMs] is where the test says the audio has got to. */
    private class FakeOut(val onEnd: () -> Unit) : AudioOut {
        override var positionMs = 0L
        var playing = false
        var released = false
        val seeks = mutableListOf<Long>()
        override fun seekTo(ms: Long) { seeks += ms; positionMs = ms }
        override fun start() { playing = true }
        override fun pause() { playing = false }
        override fun release() { released = true; playing = false }
    }

    private val opened = mutableListOf<FakeOut>()
    private val open: (onEnd: () -> Unit) -> AudioOut = { onEnd -> FakeOut(onEnd).also { opened += it } }
    private val player get() = opened.last()

    /** Plays until [ms] (the fake's clock) and lets the screen's 5-a-second loop look. */
    private fun Playback.playTo(ms: Long) {
        player.positionMs = ms
        tick()
    }

    private fun lockScreen(p: Playback): Playback {
        p.pause() // leaving the app pauses (ON_STOP) before the lock screen appears
        p.release()
        return Playback.restore(p.saved(), open)
    }

    @Test
    fun afterTheLockScreenPlayContinuesFromTheSameSpot() {
        val p = Playback(open)
        p.toggle()
        p.playTo(61_400)
        val again = lockScreen(p)
        assertTrue(opened[0].released)
        assertFalse(again.isPlaying)
        assertEquals(61_400L, again.positionMs) // the slider shows the spot before anything plays

        again.toggle()
        assertEquals(2, opened.size)
        assertEquals(listOf(61_400L), player.seeks) // the new player starts there, not at 0:00
        assertTrue(player.playing && again.isPlaying)
    }

    @Test
    fun pauseRemembersTheExactSpotNotTheLastTick() {
        val p = Playback(open)
        p.toggle()
        p.playTo(10_000)
        player.positionMs = 10_150 // played on a little after the last tick
        p.pause()
        assertEquals(10_150L, p.positionMs)
    }

    @Test
    fun aLinesPlayButtonStopsAtTheLinesEnd() {
        val p = Playback(open)
        p.playRange(20_000, 25_000)
        assertEquals(listOf(20_000L), player.seeks)
        assertTrue(p.isPlayingRange(20_000, 25_000))
        p.playTo(24_800)
        assertTrue(p.isPlaying)
        p.playTo(25_050)
        assertFalse(p.isPlaying)
        assertFalse(player.playing)
    }

    @Test
    fun aLinesPlayButtonContinuesInsideTheLineAfterTheLockScreen() {
        // The Correct box: ▶ "Play this line", the screen locks halfway, unlock, ▶ again.
        val p = Playback(open)
        p.playRange(20_000, 25_000)
        p.playTo(22_300)
        val again = lockScreen(p)
        again.playRange(20_000, 25_000)
        assertEquals(listOf(22_300L), player.seeks)
        // ...and it still stops at the line's end.
        again.playTo(25_000)
        assertFalse(again.isPlaying)
    }

    @Test
    fun aLinesPlayButtonContinuesAfterItsOwnPause() {
        val p = Playback(open)
        p.playRange(20_000, 25_000)
        p.playTo(21_000)
        p.pause()
        p.playRange(20_000, 25_000)
        assertEquals(listOf(20_000L, 21_000L), player.seeks)
    }

    @Test
    fun aLinePlayedToItsEndStartsOverOnTheNextPress() {
        val p = Playback(open)
        p.playRange(20_000, 25_000)
        p.playTo(25_100)
        p.playRange(20_000, 25_000)
        assertEquals(20_000L, player.seeks.last())
    }

    @Test
    fun anotherLineStartsAtItsOwnStart() {
        val p = Playback(open)
        p.playRange(20_000, 25_000)
        p.playTo(22_000)
        p.pause()
        p.playRange(21_000, 30_000) // e.g. part 2 of the same long line: a different stretch
        assertEquals(21_000L, player.seeks.last())
    }

    @Test
    fun theMainPlayButtonPlaysOnPastTheLine() {
        val p = Playback(open)
        p.playRange(20_000, 25_000)
        p.playTo(22_000)
        p.pause()
        p.toggle() // ▶ in the player bar: continue, no stop at the line's end
        p.playTo(26_000)
        assertTrue(p.isPlaying)
    }

    @Test
    fun tappingALinePlaysOnFromIt() {
        val p = Playback(open)
        p.playFrom(90_000)
        p.playTo(200_000)
        assertTrue(p.isPlaying)
        assertEquals(200_000L, p.positionMs)
    }

    @Test
    fun theEndOfTheRecordingStartsOverNextTime() {
        val p = Playback(open)
        p.toggle()
        p.playTo(41_000)
        player.onEnd()
        assertFalse(p.isPlaying)
        assertEquals(0L, p.positionMs)
        p.toggle()
        assertEquals(0L, player.seeks.last())
    }

    @Test
    fun theSliderWithoutAPlayerOnlyRemembersTheSpot() {
        val p = Playback(open)
        p.seekTo(5_000)
        assertTrue(opened.isEmpty()) // no player opened just for dragging
        p.toggle()
        assertEquals(listOf(5_000L), player.seeks)
    }

    @Test
    fun theSliderWhilePlayingMovesThePlayer() {
        val p = Playback(open)
        p.toggle()
        p.seekTo(7_000)
        assertEquals(7_000L, player.seeks.last())
        assertTrue(p.isPlaying)
    }

    @Test
    fun aMissingFileNeverOpensAPlayer() {
        val p = Playback(open, missing = { true })
        p.toggle()
        p.playRange(0, 1_000)
        assertTrue(opened.isEmpty())
        assertFalse(p.isPlaying)
        assertTrue(p.failed)
    }

    @Test
    fun theSpotWaitsForTheFileToBeKnown() {
        // After the lock screen, a conversation's note (and so its file) loads a moment after the spot is restored.
        var fileKnown = false
        val p = Playback.restore(longArrayOf(61_400, Playback.NO_RANGE, Playback.NO_RANGE), open, missing = { !fileKnown })
        assertTrue(p.failed)
        fileKnown = true
        assertFalse(p.failed)
        p.toggle()
        assertEquals(listOf(61_400L), player.seeks)
    }

    @Test
    fun anUnreadableFileShowsAsFailed() {
        val errors = mutableListOf<Exception>()
        val p = Playback({ throw IllegalStateException("bad file") }, onError = { errors += it })
        p.toggle()
        assertEquals(1, errors.size)
        assertTrue(p.failed)
        assertFalse(p.isPlaying)
    }

    @Test
    fun releasingTwiceIsHarmless() {
        val p = Playback(open)
        p.toggle()
        p.release()
        p.release()
        assertFalse(p.isPlaying)
    }

    @Test
    fun whatIsSavedIsTheSpotAndTheLine() {
        val p = Playback(open)
        assertArrayEquals(longArrayOf(0, Playback.NO_RANGE, Playback.NO_RANGE), p.saved())
        p.playRange(3_000, 4_000)
        p.playTo(3_500)
        assertArrayEquals(longArrayOf(3_500, 3_000, 4_000), p.saved())
        val restored = Playback.restore(p.saved(), open)
        assertArrayEquals(p.saved(), restored.saved())
    }
}
