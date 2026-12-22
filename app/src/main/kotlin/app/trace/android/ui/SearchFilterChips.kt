@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.ui

import android.app.DatePickerDialog
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.trace.android.search.DateFilter
import app.trace.android.search.KindFilter
import app.trace.android.search.LanguageFilter
import app.trace.android.search.SearchFilter
import java.time.LocalDate

/**
 * The filters under the search box (decision 460): the type buttons (new look, decision 616), then the
 * Date and Language chips, and "Ask about these" once there are results. They exist only while the search is open, so the home screen looks as before.
 * Each chip opens a small menu; a chip that is set is shown selected with what it's set to ("Voice", "This
 * week"). A later "Person" chip (people pages) goes next to Language.
 */
@Composable
fun SearchFilterChips(filter: SearchFilter, onChange: (SearchFilter) -> Unit, askCount: Int?, onAsk: () -> Unit) {
    val context = LocalContext.current
    // Type: several at once, as one connected button group (decision 616): each kind is a toggle, so
    // what's on is visible at a glance, without opening a menu. None on = any type.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val kinds = KindFilter.entries
        kinds.forEachIndexed { i, kind ->
            val on = kind in filter.kinds
            ToggleButton(
                checked = on,
                onCheckedChange = { onChange(filter.copy(kinds = if (on) filter.kinds - kind else filter.kinds + kind)) },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    kinds.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                // Read as a checkbox ("Voice, checked"): several can be on at once.
                modifier = Modifier.semantics { role = Role.Checkbox },
            ) { Text(kind.label, maxLines = 1) }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        MenuChip(label = filter.dateLabel(), selected = filter.date != null) { close ->
            DropdownMenuItem(text = { Text("Any date") }, onClick = { close(); onChange(filter.copy(date = null, from = null, to = null)) })
            DateFilter.entries.forEach { date ->
                DropdownMenuItem(
                    text = { Text(date.label) },
                    onClick = {
                        close()
                        if (date == DateFilter.RANGE) pickRange(context) { from, to -> onChange(filter.copy(date = date, from = from, to = to)) }
                        else onChange(filter.copy(date = date, from = null, to = null))
                    },
                )
            }
        }
        MenuChip(label = filter.language?.label ?: "Language", selected = filter.language != null) { close ->
            DropdownMenuItem(text = { Text("Any language") }, onClick = { close(); onChange(filter.copy(language = null)) })
            LanguageFilter.entries.forEach { language ->
                DropdownMenuItem(text = { Text(language.label) }, onClick = { close(); onChange(filter.copy(language = language)) })
            }
        }
        if (askCount != null) {
            AssistChip(
                onClick = {
                    if (askCount == 0) Toast.makeText(context, "No notes to ask about", Toast.LENGTH_SHORT).show() else onAsk()
                },
                label = { Text(if (askCount == 1) "Ask about this note" else "Ask about these $askCount") },
            )
        }
    }
}

/** A filter chip that opens a menu; [items] gets a function that closes it. */
@Composable
internal fun MenuChip(label: String, selected: Boolean, items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = selected, onClick = { open = true }, label = { Text(label) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

/** Android's date dialog twice: the first day, then the last (as Remind me's "Pick a time" uses it). */
internal fun pickRange(context: Context, onPicked: (LocalDate, LocalDate) -> Unit) {
    val today = LocalDate.now()
    fun dialog(title: String, start: LocalDate, then: (LocalDate) -> Unit) =
        DatePickerDialog(context, { _, y, m, d -> then(LocalDate.of(y, m + 1, d)) }, start.year, start.monthValue - 1, start.dayOfMonth).apply {
            setTitle(title)
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    dialog("From", today.minusDays(7)) { from -> dialog("To", today) { to -> onPicked(from, to) } }
}
