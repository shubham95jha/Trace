package app.trace.android.ui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Brings the newest question (item [index]) to the top of the list, with its answer below it (Ask and Chat). A list can't
 * scroll past its end, so a new question first stops at the bottom, and the answer then grew out of sight below the
 * screen. So this scrolls on as the answer grows, until the question is at the top, the answer is finished
 * ([answering] false) or you scroll yourself.
 */
suspend fun LazyListState.followAnswer(index: () -> Int, answering: () -> Boolean) = coroutineScope {
    fun below() = index() > firstVisibleItemIndex && canScrollForward
    val follow = launch {
        if (index() >= 0) animateScrollToItem(index())
        snapshotFlow { layoutInfo to answering() }
            .takeWhile { (_, going) -> going && index() > firstVisibleItemIndex }
            .collect { if (below()) scrollToItem(index()) }
        withFrameNanos { } // the finished answer's last rows are laid out
        if (below()) animateScrollToItem(index())
    }
    val touch = launch {
        interactionSource.interactions.first { it is DragInteraction.Start }
        follow.cancel()
    }
    follow.join()
    touch.cancel()
}
