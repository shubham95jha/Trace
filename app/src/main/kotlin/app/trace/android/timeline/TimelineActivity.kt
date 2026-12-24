@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.trace.android.ui.AfterOpenNote
import app.trace.android.ui.openNote
import app.trace.android.search.DateFilter
import app.trace.android.ui.MenuChip
import app.trace.android.ui.components.kindIcon
import app.trace.android.ui.pickRange
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.theme.GroupedRow
import app.trace.android.ui.theme.KindShapeIcon
import app.trace.android.ui.theme.ShapedIcon
import app.trace.android.ui.theme.TraceLargeTopBar
import app.trace.android.ui.theme.TraceLoading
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
            AfterOpenNote {
                TimelineScreen(
                    state,
                    onBack = ::finish,
                    onFilter = viewModel::setFilter,
                    onLoadMore = viewModel::loadMore,
                    onOpen = { item -> open(context, item) },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onScreenShown()
    }

    private fun open(context: Context, item: TimelineItem) {
        if (item.kind == TimelineKind.TASK) {
            app.trace.android.tasks.openTasks(context, show = item.taskId) // decisions 671, 853
        } else if (item.noteType == NoteType.CONVERSATION) {
            openConversation(context, item.noteId, item.openAt)
        } else {
            openNote(context, item.noteId, item.openAt) // on top: back returns here (decision 854)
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
    // New look (decision 616): a large title that shrinks as you scroll, the filters under it, and each day
    // one rounded card of rows.
    val topBarScroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(topBarScroll.nestedScrollConnection),
        topBar = {
            Surface {
                Column(Modifier.fillMaxWidth()) {
                    TraceLargeTopBar(
                        "Timeline",
                        onBack = onBack,
                        scrollBehavior = topBarScroll,
                        subtitle = "Everything in Trace, newest first",
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            scrolledContainerColor = MaterialTheme.colorScheme.surface,
                        ),
                    )
                    FilterChips(state, onFilter)
                }
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 24.dp),
        ) {
            for ((day, rows) in days) {
                item(key = "day:$day") {
                    SectionLabel(TimelineDays.label(day, today), Modifier.padding(start = 12.dp, top = 20.dp, bottom = 8.dp))
                }
                itemsIndexed(rows, key = { _, item -> item.key }) { i, item -> Row(item, zone, i, rows.size, onOpen) }
            }
            item(key = "end") {
                Box(Modifier.fillMaxWidth().padding(16.dp).windowInsetsPadding(WindowInsets.navigationBars), contentAlignment = Alignment.Center) {
                    when {
                        state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
                        state.loading -> TraceLoading(size = 40.dp)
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

/** One entry: its shape (the note kind's, or its own for reminders, ticks and corrections), title, detail, time. */
@Composable
private fun Row(item: TimelineItem, zone: ZoneId, index: Int, count: Int, onOpen: (TimelineItem) -> Unit) {
    GroupedRow(index = index, count = count, onClick = { onOpen(item) }) {
        when (item.kind) {
            TimelineKind.REMINDER, TimelineKind.TASK, TimelineKind.TICK, TimelineKind.CORRECTIONS -> {
                val c = MaterialTheme.colorScheme
                val (polygon, container, content) = when (item.kind) {
                    TimelineKind.REMINDER -> Triple(MaterialShapes.Sunny, c.tertiaryContainer, c.onTertiaryContainer)
                    TimelineKind.TICK, TimelineKind.TASK -> Triple(MaterialShapes.Cookie6Sided, c.secondaryContainer, c.onSecondaryContainer)
                    else -> Triple(MaterialShapes.Pentagon, c.surfaceContainerHighest, c.onSurfaceVariant)
                }
                ShapedIcon(iconOf(item), polygon, container, content, size = 36.dp)
            }
            else -> KindShapeIcon(item.noteType, size = 36.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            item.detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            TimelineDays.time(item.at, zone),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun iconOf(item: TimelineItem): Int = when (item.kind) {
    TimelineKind.REMINDER -> R.drawable.ic_alarm
    TimelineKind.TICK, TimelineKind.TASK -> R.drawable.ic_check_circle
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
        if (filter.active) TextButton(onClick = { onFilter(TimelineFilter()) }, shapes = ButtonDefaults.shapes()) { Text("Clear") }
    }
}
