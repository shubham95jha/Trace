package app.trace.android.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lock's timing rules, with a clock the test moves by hand. */
class LockPolicyTest {

    private var now = 1_000_000L // ms; any start value works, only differences count

    private fun policy(
        enabled: Boolean = true,
        timeout: Long = 60_000,
        canAuthenticate: Boolean = true,
    ) = LockPolicy(clock = { now }, enabled = enabled, timeoutMillis = timeout, canAuthenticate = canAuthenticate)

    /** A policy that has just been unlocked and is on screen. */
    private fun unlocked(timeout: Long = 60_000) = policy(timeout = timeout).apply {
        onReturn() // first screen appears
        onUnlocked()
    }

    private fun LockPolicy.awayFor(millis: Long) {
        onLeave()
        now += millis
        onReturn()
    }

    @Test
    fun startsLocked() {
        val p = policy()
        p.onReturn()
        assertTrue(p.showLock)
    }

    @Test
    fun startsOpenWhenLockIsOff() {
        val p = policy(enabled = false)
        p.onReturn()
        assertFalse(p.showLock)
    }

    @Test
    fun unlockOpens() {
        assertFalse(unlocked().showLock)
    }

    @Test
    fun shortAbsenceStaysUnlocked() {
        val p = unlocked()
        p.awayFor(59_999)
        assertFalse(p.showLock)
    }

    @Test
    fun absenceOfExactlyTheTimeoutLocks() {
        val p = unlocked()
        p.awayFor(60_000)
        assertTrue(p.showLock)
    }

    @Test
    fun longAbsenceLocks() {
        val p = unlocked()
        p.awayFor(3_600_000)
        assertTrue(p.showLock)
    }

    @Test
    fun immediatelyLocksOnAnyReturn() {
        val p = unlocked(timeout = 0)
        p.awayFor(0)
        assertTrue(p.showLock)
    }

    @Test
    fun separateShortAbsencesDontAddUp() {
        val p = unlocked()
        repeat(5) {
            p.awayFor(40_000) // 5 × 40 s away, each shorter than 1 minute
            now += 1_000 // and a moment on screen in between
        }
        assertFalse(p.showLock)
    }

    @Test
    fun returnWithoutLeavingChangesNothing() {
        // e.g. a second Trace screen opening while the first is still visible
        val p = unlocked(timeout = 0)
        now += 10_000_000
        p.onReturn()
        assertFalse(p.showLock)
    }

    @Test
    fun timeoutChangedWhileAwayAppliesOnReturn() {
        val p = unlocked(timeout = 3_600_000)
        p.onLeave()
        p.setTimeout(30_000)
        now += 45_000
        p.onReturn()
        assertTrue(p.showLock)
    }

    @Test
    fun unlockArrivingWhileAwayIsNotUndoneByTheReturn() {
        // The prompt's "yes" can arrive while Trace is briefly out of view.
        // With "Immediately", the return must not lock straight away again.
        val p = policy(timeout = 0)
        p.onReturn()
        p.onLeave() // locked: nothing to time
        p.onUnlocked()
        now += 500
        p.onReturn()
        assertFalse(p.showLock)
    }

    @Test
    fun stayingLockedWhileAwayStaysLocked() {
        val p = policy()
        p.onReturn()
        p.awayFor(1_000)
        assertTrue(p.showLock)
    }

    @Test
    fun clockGoingBackwardsLocks() {
        val p = unlocked()
        p.onLeave()
        now -= 5_000 // can't happen with elapsedRealtime; if it does, err on the safe side
        p.onReturn()
        assertTrue(p.showLock)
    }

    @Test
    fun turningLockOffOpensAndNeverLocks() {
        val p = policy()
        p.onReturn()
        p.setEnabled(false)
        assertFalse(p.showLock)
        p.awayFor(10_000_000)
        assertFalse(p.showLock)
    }

    @Test
    fun turningLockOnInsideTheAppDoesNotLockOnTheSpot() {
        val p = policy(enabled = false)
        p.onReturn()
        p.setEnabled(true)
        assertFalse(p.showLock)
        p.awayFor(60_000)
        assertTrue(p.showLock)
    }

    @Test
    fun noScreenLockNeverLocksYouOut() {
        val p = policy(canAuthenticate = false)
        p.onReturn()
        assertFalse(p.showLock)
        assertFalse(p.takeAutoPrompt())
    }

    @Test
    fun screenLockAddedLaterStartsLocking() {
        val p = policy(canAuthenticate = false)
        p.onReturn()
        p.onLeave()
        p.setCanAuthenticate(true) // AppLock re-checks at every return
        p.onReturn()
        assertTrue(p.showLock)
    }

    @Test
    fun screenLockRemovedWhileLockedLetsYouIn() {
        val p = policy()
        p.onReturn()
        p.setCanAuthenticate(false)
        assertFalse(p.showLock)
    }

    @Test
    fun autoPromptOncePerArrival() {
        val p = policy()
        p.onReturn()
        assertTrue(p.takeAutoPrompt())
        assertFalse(p.takeAutoPrompt()) // cancelled: the user taps Unlock now
        p.awayFor(1_000)
        assertTrue(p.takeAutoPrompt()) // came back while still locked: ask again
    }

    @Test
    fun noAutoPromptWhenUnlocked() {
        val p = unlocked()
        p.awayFor(1_000)
        assertFalse(p.takeAutoPrompt())
    }

    @Test
    fun autoPromptAfterRelock() {
        val p = unlocked()
        p.awayFor(60_000)
        assertTrue(p.takeAutoPrompt())
    }

    @Test
    fun timeoutChoices() {
        assertEquals(LockTimeout.MINUTE_1, LockTimeout.DEFAULT)
        assertEquals(LockTimeout.MINUTES_5, LockTimeout.fromMillis(300_000))
        assertEquals(LockTimeout.IMMEDIATELY, LockTimeout.fromMillis(0))
        assertEquals(LockTimeout.DEFAULT, LockTimeout.fromMillis(12_345)) // unknown stored value
        // Shortest first, as the settings screen lists them.
        assertEquals(LockTimeout.entries.sortedBy { it.millis }, LockTimeout.entries)
    }
}
