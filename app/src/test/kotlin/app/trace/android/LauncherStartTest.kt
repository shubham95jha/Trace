package app.trace.android

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MainActivity's check for an extra notes list stacked on top by the icon (decision 232). */
class LauncherStartTest {

    private val icon = setOf(Intent.CATEGORY_LAUNCHER)

    @Test
    fun theIconOverAnOpenTraceClosesTheExtraCopy() {
        assertTrue(isRepeatLauncherStart(isTaskRoot = false, action = Intent.ACTION_MAIN, categories = icon))
    }

    @Test
    fun theFirstStartFromTheIconOpensNormally() {
        assertFalse(isRepeatLauncherStart(isTaskRoot = true, action = Intent.ACTION_MAIN, categories = icon))
    }

    @Test
    fun otherWaysInAreLeftAlone() {
        // `adb shell am start -n …` (no action, no category), e.g. QA after an install.
        assertFalse(isRepeatLauncherStart(isTaskRoot = false, action = null, categories = null))
        // ACTION_MAIN without the icon's category (some shortcuts and tools).
        assertFalse(isRepeatLauncherStart(isTaskRoot = false, action = Intent.ACTION_MAIN, categories = emptySet()))
        // Something that isn't ACTION_MAIN, even with the launcher category.
        assertFalse(isRepeatLauncherStart(isTaskRoot = false, action = Intent.ACTION_VIEW, categories = icon))
    }
}
