package app.trace.android.timeline

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.conversation.openConversation
import app.trace.android.data.NoteType
import app.trace.android.lock.setLockedContent
import app.trace.android.reminders.Reminders
import app.trace.android.search.DateFilter
import app.trace.android.ui.MenuChip
import app.trace.android.ui.components.kindIcon
import app.trace.android.ui.pickRange
import java.time.LocalDate
import java.time.ZoneId

/** ⋮ → "Timeline" (decision 607). */
@Composable
fun TimelineMenuItem(closeMenu: () -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem(text = { Text("Timeline") }, onClick = { closeMenu(); openTimeline(context) })
}

fun openTimeline(context: Context) {
    context.startActivity(Intent(context, TimelineActivity::class.java))
}

/**
 * Everything Trace holds, newest first, grouped by day (decisions 600–607): notes, voice notes, conversations,
 * screenshots, reminders, ticked boxes and corrections. Behind the app lock, and FLAG_SECURE like every Trace
 * screen (setLockedContent). A tap opens the note.
 */
class TimelineActivity : ComponentActivity() {
    private val viewModel: TimelineViewModel by viewModels { TimelineViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setLockedContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val context = LocalContext.current
            TimelineScreen(
                state,
                onBack = ::finish,
                onFilter = viewModel::setFilter,
                onLoadMore = viewModel::loadMore,
                onOpen = { item -> open(context, item) },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onScreenShown()
    }

    private fun open(context: Context, item: TimelineItem) {
        if (item.noteType == NoteType.CONVERSATION) {
            openConversation(context, item.noteId)
        } else {
            // The notes screen opens it, the same way a tapped reminder does (ui/OpenNoteRequests.kt).
            context.startActivity(Reminders.openIntent(context, item.noteId))
        }
    }
}

@Composable
fun TimelineScreen(
    state: TimelineState,
    onBack: () -> Unit,
    onFilter: (TimelineFilter) -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (TimelineItem) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(zone)
    val days = remember(state.items) { TimelineDays.group(state.items, zone) }
    val listState = rememberLazyListState()
    LoadMoreNearEnd(listState, state.items.size, onLoadMore)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Surface {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
                Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
                    Text("Timeline", style = MaterialTheme.typography.titleLarge)
                }
                FilterChips(state, onFilter)
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            for ((day, rows) in days) {
                item(key = "day:$day") {
                    Text(
                        TimelineDays.label(day, today),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                    )
                }
                items(rows, key = { it.key }) { item -> Row(item, zone, onOpen) }
            }
            item(key = "end") {
                Box(Modifier.fillMaxWidth().padding(16.dp).windowInsetsPadding(WindowInsets.navigationBars), contentAlignment = Alignment.Center) {
                    when {
                        state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
                        state.loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        state.items.isEmpty() -> Text(
                            if (state.filter.active) "Nothing matches these filters." else "Nothing yet. Notes, reminders and corrections show up here.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.done -> Text("That's everything.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Asks for the next page when the last rows come into view. */
@Composable
private fun LoadMoreNearEnd(listState: LazyListState, count: Int, onLoadMore: () -> Unit) {
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 8
        }
    }
    LaunchedEffect(nearEnd, count) { if (nearEnd) onLoadMore() }
}

@Composable
private fun Row(item: TimelineItem, zone: ZoneId, onOpen: (TimelineItem) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onOpen(item) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(iconOf(item)), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            item.detail?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            TimelineDays.time(item.at, zone),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

private fun iconOf(item: TimelineItem): Int = when (item.kind) {
    TimelineKind.REMINDER -> R.drawable.ic_alarm
    TimelineKind.TICK -> R.drawable.ic_check_circle
    TimelineKind.CORRECTIONS -> R.drawable.ic_detail_edit
    else -> kindIcon(item.noteType)
}

/** Type (several), Person (one), Date (search's choices, decision 460). */
@Composable
private fun FilterChips(state: TimelineState, onFilter: (TimelineFilter) -> Unit) {
    val filter = state.filter
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MenuChip(
            label = when (filter.kinds.size) {
                0 -> "Type"
                1 -> filter.kinds.first().label
                else -> "${filter.kinds.size} types"
            },
            selected = filter.kinds.isNotEmpty(),
        ) { close ->
            DropdownMenuItem(text = { Text("Any type") }, onClick = { close(); onFilter(filter.copy(kinds = emptySet())) })
            TimelineKind.entries.forEach { kind ->
                val on = kind in filter.kinds
                DropdownMenuItem(
                    text = { Text((if (on) "✓ " else "") + kind.label) },
                    onClick = { onFilter(filter.copy(kinds = if (on) filter.kinds - kind else filter.kinds + kind)) },
                )
            }
        }
        MenuChip(label = filter.personName ?: "Person", selected = filter.personId != null) { close ->
            DropdownMenuItem(text = { Text("Anyone") }, onClick = { close(); onFilter(filter.copy(personId = null, personName = null)) })
            if (state.people.isEmpty()) {
                DropdownMenuItem(text = { Text("No people yet: name a speaker in a conversation") }, onClick = close, enabled = false)
            }
            state.people.forEach { p ->
                DropdownMenuItem(text = { Text(p.name) }, onClick = { close(); onFilter(filter.copy(personId = p.id, personName = p.name)) })
            }
        }
        MenuChip(label = filter.dateLabel(), selected = filter.date != null) { close ->
            DropdownMenuItem(text = { Text("Any date") }, onClick = { close(); onFilter(filter.copy(date = null, from = null, to = null)) })
            DateFilter.entries.forEach { date ->
                DropdownMenuItem(
                    text = { Text(date.label) },
                    onClick = {
                        close()
                        if (date == DateFilter.RANGE) pickRange(context) { from, to -> onFilter(filter.copy(date = date, from = from, to = to)) }
                        else onFilter(filter.copy(date = date, from = null, to = null))
                    },
                )
            }
        }
        if (filter.active) TextButton(onClick = { onFilter(TimelineFilter()) }) { Text("Clear") }
    }
}
