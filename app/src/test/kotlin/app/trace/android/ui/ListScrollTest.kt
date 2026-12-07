package app.trace.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListScrollTest {

    private val none = emptyList<String>()

    @Test
    fun newSearchResultsAlwaysStartAtTheTop() {
        // "mi" showed note 9 first; "milk" puts 1, 15, 13 above it. Even if the user is scrolled down, go up.
        assertTrue(shouldScrollToTop(wordsBefore = listOf("mi"), wordsAfter = listOf("milk"), before = listOf(9L, 20L), after = listOf(1L, 15L, 13L, 9L, 20L), firstVisibleIndex = 3))
    }

    @Test
    fun sameSearchResultsDoNotMoveTheList() {
        assertFalse(shouldScrollToTop(wordsBefore = listOf("milk"), wordsAfter = listOf("milk"), before = listOf(1L, 2L), after = listOf(1L, 2L), firstVisibleIndex = 1))
    }

    @Test
    fun theSameSearchChangingWhileYouReadDoesNotJump() {
        // Decision 235: you opened conversation 7 from the results for "car", corrected it, came back;
        // its new text or meaning reorders the results. Scrolled down to it: stay there.
        assertFalse(shouldScrollToTop(wordsBefore = listOf("car"), wordsAfter = listOf("car"), before = listOf(3L, 9L, 7L), after = listOf(7L, 3L, 9L), firstVisibleIndex = 2))
        // A result dropping out lower down doesn't move the list either.
        assertFalse(shouldScrollToTop(wordsBefore = listOf("car"), wordsAfter = listOf("car"), before = listOf(3L, 9L, 7L), after = listOf(3L, 7L), firstVisibleIndex = 0))
    }

    @Test
    fun aNewMatchOnTopOfTheSameSearchFollowsOnlyWhenAtTheTop() {
        assertTrue(shouldScrollToTop(wordsBefore = listOf("car"), wordsAfter = listOf("car"), before = listOf(3L, 9L), after = listOf(12L, 3L, 9L), firstVisibleIndex = 0))
        assertFalse(shouldScrollToTop(wordsBefore = listOf("car"), wordsAfter = listOf("car"), before = listOf(3L, 9L), after = listOf(12L, 3L, 9L), firstVisibleIndex = 5))
    }

    @Test
    fun newNoteOnTopFollowsOnlyWhenAtTheTop() {
        assertTrue(shouldScrollToTop(wordsBefore = none, wordsAfter = none, before = listOf(5L, 4L), after = listOf(6L, 5L, 4L), firstVisibleIndex = 1))
        assertFalse(shouldScrollToTop(wordsBefore = none, wordsAfter = none, before = listOf(5L, 4L), after = listOf(6L, 5L, 4L), firstVisibleIndex = 8))
    }

    @Test
    fun editingANoteLowerDownDoesNotJump() {
        assertFalse(shouldScrollToTop(wordsBefore = none, wordsAfter = none, before = listOf(5L, 4L, 3L), after = listOf(5L, 3L), firstVisibleIndex = 0))
    }

    @Test
    fun comingBackToAnUnchangedListDoesNotJump() {
        // Back from a conversation, or after the lock screen: the same notes, the same (no) search.
        assertFalse(shouldScrollToTop(wordsBefore = none, wordsAfter = none, before = listOf(5L, 4L, 3L), after = listOf(5L, 4L, 3L), firstVisibleIndex = 2))
    }

    @Test
    fun closingSearchShowsTheNewestNoteFirst() {
        // The full list re-anchors on the last search result (index 10 by now): still go up.
        assertTrue(shouldScrollToTop(wordsBefore = listOf("milk"), wordsAfter = none, before = listOf(10L, 28L), after = listOf(28L, 27L, 10L), firstVisibleIndex = 10))
    }

    @Test
    fun aNewSearchWithTheSameResultsHasNothingToMove() {
        assertFalse(shouldScrollToTop(wordsBefore = listOf("mil"), wordsAfter = listOf("milk"), before = listOf(1L, 2L), after = listOf(1L, 2L), firstVisibleIndex = 4))
    }
}
