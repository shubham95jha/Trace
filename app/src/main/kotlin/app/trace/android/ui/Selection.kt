package app.trace.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.data.Note

/**
 * The bar that replaces the home screen's top part while notes are ticked (decision 336):
 * ✕ (stop selecting), "3 selected", then Select all, Pin or Unpin, and Delete.
 *
 * [allPinned]: every ticked note is already pinned, so the pin button unpins them. Otherwise it pins
 * the ones that aren't (decision 335), the way Google Keep's pin button works on a mixed selection.
 */
@Composable
internal fun SelectionBar(
    count: Int,
    allSelected: Boolean,
    allPinned: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onPin: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    // secondaryContainer: a clearly different colour, so it's obvious taps now tick notes instead of opening them.
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Stop selecting")
            }
            Text(
                "$count selected",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            if (!allSelected) {
                IconButton(onClick = onSelectAll) {
                    Icon(painterResource(R.drawable.ic_select_all), contentDescription = "Select all")
                }
            }
            IconButton(onClick = { onPin(!allPinned) }) {
                if (allPinned) Icon(painterResource(R.drawable.ic_pin), contentDescription = "Unpin")
                else Icon(painterResource(R.drawable.ic_pin_outline), contentDescription = "Pin")
            }
            IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete")
            }
        }
    }
}

/**
 * The home list without a search, split for display (decision 335): pinned notes first (most recently
 * pinned on top), then every other note, newest first. Search results are never split: there the best
 * match comes first whether it's pinned or not.
 */
internal data class HomeSections(val pinned: List<Note>, val recent: List<Note>)

internal fun homeSections(notes: List<Note>): HomeSections {
    val (pinned, recent) = notes.partition { it.pinnedAt != null }
    // sortedWith is stable: notes pinned in the same tap keep the list's order (newest first).
    return HomeSections(pinned.sortedWith(compareByDescending { it.pinnedAt }), recent)
}

/** A ticked note's mark: the tick in a circle, in the kind icon's place and size. */
@Composable
internal fun SelectedMark() {
    Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(R.drawable.ic_check_circle),
            contentDescription = "Selected",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
    }
}
