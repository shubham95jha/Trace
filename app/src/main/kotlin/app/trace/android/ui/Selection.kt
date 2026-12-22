@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.data.Note
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * What the floating toolbar shows while notes are ticked (decision 336, new look decision 616, decision 640):
 * ✕ (stop selecting), "3 selected", Pin or Unpin, Delete, and ⋮ with Share, Ask about these and Select all.
 * The toolbar at the bottom, under your thumb, turns into these actions, on the home list and on search
 * results alike (decision 640: before, the search hid the toolbar, so ticked results had no actions).
 *
 * Only four icons fit beside "12 selected" on a phone, so the three less frequent actions sit in ⋮, with
 * words instead of icons (decision 641).
 *
 * [pins]: what the pin button does, from [pinsSelection]: true = Pin, false = Unpin.
 */
@Composable
internal fun RowScope.SelectionActions(
    count: Int,
    allSelected: Boolean,
    pins: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onPin: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onAsk: () -> Unit,
) {
    IconButton(onClick = onClose, shapes = IconButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_close), contentDescription = "Stop selecting")
    }
    Text(
        "$count selected",
        style = MaterialTheme.typography.titleMediumEmphasized,
        maxLines = 1,
        modifier = Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
    IconButton(onClick = { onPin(pins) }, shapes = IconButtonDefaults.shapes()) {
        if (pins) Icon(painterResource(R.drawable.ic_pin_outline), contentDescription = "Pin")
        else Icon(painterResource(R.drawable.ic_pin), contentDescription = "Unpin")
    }
    IconButton(onClick = onDelete, shapes = IconButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete")
    }
    var more by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { more = true }, shapes = IconButtonDefaults.shapes()) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More actions")
        }
        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
            DropdownMenuItem(
                text = { Text("Share") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_share), contentDescription = null) },
                onClick = { more = false; onShare() },
            )
            DropdownMenuItem(
                text = { Text("Ask about these") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_home_ask), contentDescription = null) },
                onClick = { more = false; onAsk() },
            )
            if (!allSelected) {
                DropdownMenuItem(
                    text = { Text("Select all") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_select_all), contentDescription = null) },
                    onClick = { more = false; onSelectAll() },
                )
            }
        }
    }
}

/**
 * What the pin button does for these ticked notes (decision 335): true = Pin, false = Unpin.
 * Unpin only when every one is already pinned; a mixed selection pins the ones that aren't, the way
 * Google Keep's pin button works. Nothing ticked: Pin (the button isn't shown then anyway).
 */
internal fun pinsSelection(selected: List<Note>): Boolean = selected.isEmpty() || selected.any { it.pinnedAt == null }

/** The ticked notes among [shown], in the list's order: what Share and "Ask about these" use. */
internal fun selectedInOrder(shown: List<Note>, selected: Set<Long>): List<Note> = shown.filter { it.id in selected }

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

/** One day group of the home list (decision 616): its label and its notes, in the list's order. */
internal data class DayGroup(val label: String, val notes: List<Note>)

/**
 * Splits the home list into day groups: "Today", "Yesterday", "This week", "Earlier this month", then one
 * group per month ("November", or "November 2025" for another year). Each group is drawn as one card.
 * A run of notes with the same label makes one group; the list's own order is never changed, so a note
 * dated out of order just starts a new small group instead of moving.
 */
internal fun dayGroups(notes: List<Note>, now: ZonedDateTime): List<DayGroup> {
    val today = now.toLocalDate()
    val groups = mutableListOf<DayGroup>()
    var label: String? = null
    var run = mutableListOf<Note>()
    for (note in notes) {
        val l = dayLabel(Instant.ofEpochMilli(note.createdAt).atZone(now.zone).toLocalDate(), today)
        if (l != label) {
            if (label != null && run.isNotEmpty()) groups += DayGroup(label, run)
            label = l
            run = mutableListOf()
        }
        run += note
    }
    if (label != null && run.isNotEmpty()) groups += DayGroup(label, run)
    return groups
}

/** The group a note written on [day] goes in, seen from [today]. A date after today (a clock change) counts as today. */
internal fun dayLabel(day: LocalDate, today: LocalDate): String = when {
    !day.isBefore(today) -> "Today"
    day == today.minusDays(1) -> "Yesterday"
    day.isAfter(today.minusDays(7)) -> "This week"
    day.year == today.year && day.month == today.month -> "Earlier this month"
    else -> {
        val month = day.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        if (day.year == today.year) month else "$month ${day.year}"
    }
}
