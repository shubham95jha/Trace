package app.trace.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListScrollTest {

    @Test
    fun newSearchResultsAlwaysStartAtTheTop() {
        // "mi" showed note 9 first; "milk" puts 1, 15, 13 above it. Even if the user is scrolled down, go up.
        assertTrue(shouldScrollToTop(wasSearching = true, searching = true, before = listOf(9L, 20L), after = listOf(1L, 15L, 13L, 9L, 20L), firstVisibleIndex = 3))
    }

    @Test
    fun sameSearchResultsDoNotMoveTheList() {
        assertFalse(shouldScrollToTop(wasSearching = true, searching = true, before = listOf(1L, 2L), after = listOf(1L, 2L), firstVisibleIndex = 1))
    }

    @Test
    fun newNoteOnTopFollowsOnlyWhenAtTheTop() {
        assertTrue(shouldScrollToTop(wasSearching = false, searching = false, before = listOf(5L, 4L), after = listOf(6L, 5L, 4L), firstVisibleIndex = 1))
        assertFalse(shouldScrollToTop(wasSearching = false, searching = false, before = listOf(5L, 4L), after = listOf(6L, 5L, 4L), firstVisibleIndex = 8))
    }

    @Test
    fun editingANoteLowerDownDoesNotJump() {
        assertFalse(shouldScrollToTop(wasSearching = false, searching = false, before = listOf(5L, 4L, 3L), after = listOf(5L, 3L), firstVisibleIndex = 0))
    }

    @Test
    fun closingSearchShowsTheNewestNoteFirst() {
        // The full list re-anchors on the last search result (index 10 by now): still go up.
        assertTrue(shouldScrollToTop(wasSearching = true, searching = false, before = listOf(10L, 28L), after = listOf(28L, 27L, 10L), firstVisibleIndex = 10))
    }
}
