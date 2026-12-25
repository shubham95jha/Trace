package app.trace.android.watcher

import app.trace.android.ui.theme.TraceTopBar
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.android.lock.setLockedContent
import app.trace.android.ui.formatDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The ⋮ menu entry: the review list (which leads to the settings when the watcher is off). */
@Composable
fun WatcherMenuItem(closeMenu: () -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem(text = { Text("Requests to review") }, onClick = { closeMenu(); openReview(context) })
}

fun openReview(context: Context) {
    context.startActivity(Intent(context, ReviewActivity::class.java))
}

/**
 * The evening review: requests caught from your messages, oldest first, each
 * with Make task / Done / Not for me. A handled one stays as one line with Undo until the list closes. With the AI filter on (decisions 680-689): "For you"
 * first, then "Not sorted yet" and "Just conversation", both collapsed. Opened from the evening notification or the
 * ⋮ menu. Behind the app lock like every Trace screen with your data.
 */
class ReviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val watcher = Watcher.get(this)
        val appScope = (application as TraceApplication).appScope
        setLockedContent {
            ReviewScreen(
                watcher,
                onBack = ::finish,
                onSettings = { startActivity(Intent(this, WatcherSettingsActivity::class.java)) },
                // Writes in the app's scope: they finish even if you leave the screen at once.
                act = { block -> appScope.launch { block() } },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        // The list is open: the "N requests to review" notification has done its job.
        NotificationManagerCompat.from(this).cancel(EveningReview.NOTIFICATION_ID)
    }
}

@Composable
private fun ReviewScreen(
    watcher: Watcher,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    act: (suspend () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by watcher.observePending().collectAsStateWithLifecycle(initialValue = null)
    val progress by watcher.filter.progress.collectAsStateWithLifecycle()
    // Re-read on every return to the screen (from settings, or Android's access screen).
    var enabled by remember { mutableStateOf(watcher.settings.enabled) }
    var hasAccess by remember { mutableStateOf(watcher.hasAccess()) }
    var aiFilter by remember { mutableStateOf(watcher.settings.aiFilter) }
    var offerClosed by remember { mutableStateOf(watcher.settings.aiFilterOfferClosed) }
    var gemmaInstalled by remember { mutableStateOf(watcher.filter.gemmaInstalled()) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmFilter by remember { mutableStateOf(false) }
    var showConversation by remember { mutableStateOf(false) }
    var showUnsorted by remember { mutableStateOf(false) }
    val handled = remember { mutableStateMapOf<Long, HandledRequest>() }
    val snackbar = remember { SnackbarHostState() }
    LifecycleResumeEffect(Unit) {
        enabled = watcher.settings.enabled
        if (!enabled) handled.clear() // turned off: nothing caught stays behind, here either
        hasAccess = watcher.hasAccess()
        aiFilter = watcher.settings.aiFilter
        gemmaInstalled = watcher.filter.gemmaInstalled()
        onPauseOrDispose { }
    }
    LaunchedEffect(aiFilter) {
        watcher.cleanUp()
        watcher.ensureScheduled()
        watcher.filter.fixedChecks()
        // On the charger, Gemma sorts what's waiting as soon as the list opens (decision 687). Leaving the
        // screen stops it; what was sorted is kept.
        if (aiFilter) watcher.filter.sort(SortPower.CHARGER)
    }

    fun sortNow() {
        scope.launch {
            message = when (watcher.filter.sort(SortPower.ANY)) {
                AiFilter.Outcome.SORTED, AiFilter.Outcome.NOTHING_TO_SORT -> null
                AiFilter.Outcome.NO_MODEL -> "Gemma isn't imported. Import it in ⋮ → Models first."
                AiFilter.Outcome.BUSY -> "Trace is busy (recording, transcribing or answering). Try again when it's done."
                AiFilter.Outcome.STOPPED -> "Stopped: Trace got busy. The rest is sorted later."
                AiFilter.Outcome.FAILED -> "Gemma couldn't sort them this time. The list stays as the rules left it."
                AiFilter.Outcome.FILTER_OFF -> null
            }
        }
    }

    /**
     * Shows [start] at once, then what [block] made of it; null = the request is back in the list. If saving failed,
     * the row returns to what it was and a message says so.
     */
    fun handle(start: HandledRequest, block: suspend () -> HandledRequest?) {
        val id = start.item.id
        val before = handled[id]
        if (before?.working == true) return // a second tap while the first is being saved
        handled[id] = start.copy(working = true)
        act {
            var after: HandledRequest? = null
            val saved = attempt(ErrorLog.Feature.SAVE_TASK) { after = block() }
            withContext(Dispatchers.Main) {
                val row = if (saved) after?.copy(working = false) else before
                if (row != null) handled[id] = row else handled.remove(id)
            }
            if (!saved) scope.launch { snackbar.showSnackbar("Couldn't save that. Try again.") }
        }
    }

    fun makeTask(item: RequestItem) {
        val start = HandledRequest(item, HandledRequest.What.TASK)
        handle(start) { start.copy(task = checkNotNull(watcher.actions.makeTask(item)) { "No task made" }) }
    }

    fun done(item: RequestItem) {
        val start = HandledRequest(item, HandledRequest.What.DONE)
        handle(start) { watcher.actions.done(item); start }
    }

    fun notForMe(item: RequestItem) {
        val start = HandledRequest(item, HandledRequest.What.NOT_FOR_ME)
        val filterOn = aiFilter
        handle(start) { start.copy(exampleId = watcher.actions.notForMe(item, filterOn)) }
    }

    /** From "Not sorted yet" or "Just conversation" up to "For you". */
    fun forMe(item: RequestItem) {
        handled.remove(item.id) // its "Not for you" line, if it has one: the request itself is back
        act { attempt(ErrorLog.Feature.SAVE_TASK) { watcher.actions.correct(item, TriagePile.FOR_YOU) } }
    }

    fun undo(row: HandledRequest) = handle(row) {
        val back = when (row.what) {
            HandledRequest.What.TASK -> watcher.actions.undoTask(row.item, checkNotNull(row.task))
            HandledRequest.What.DONE -> watcher.actions.undoDone(row.item)
            HandledRequest.What.NOT_FOR_ME -> watcher.actions.undoNotForMe(row.item, row.exampleId)
        }
        if (!back) scope.launch { snackbar.showSnackbar("This message is already deleted, so it can't come back.") }
        if (back) null else row
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TraceTopBar(
                "Requests",
                onBack = onBack,
                actions = {
                    TextButton(onClick = onSettings) { Text("Settings") }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!enabled) {
                item {
                    InfoCard(
                        "Trace can watch your WhatsApp and SMS notifications for things people ask you " +
                            "(\"can you send me the photos\", \"kal call karna\") and list them here each evening. " +
                            "It's off.",
                        button = "Set up" to onSettings,
                    )
                }
            } else if (!hasAccess) {
                item {
                    InfoCard(
                        "Android hasn't given Trace notification access, so nothing is being caught.",
                        button = "Give access" to { context.startActivity(watcher.accessSettingsIntent()) },
                        isWarning = true,
                    )
                }
            }
            if (enabled && !aiFilter && !offerClosed && gemmaInstalled) {
                item {
                    OfferCard(
                        onTurnOn = { confirmFilter = true },
                        onNotNow = { watcher.settings.closeAiFilterOffer(); offerClosed = true },
                    )
                }
            }
            val sections = FilterRules.sections(items.orEmpty())
            if (aiFilter && enabled) {
                item {
                    if (watcher.settings.ownerName.isBlank()) {
                        Text(
                            "Tip: add your name in Settings (\"Your name in chats\"). Gemma sorts much better when it knows who \"you\" are.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilterStatus(
                        progress = progress,
                        unsorted = sections.unsorted.size,
                        gemmaInstalled = gemmaInstalled,
                        message = message,
                        onSortNow = { sortNow() },
                    )
                }
            }
            val list = items
            val rows = ReviewRow.rows(sections.forYou, handled)
            if (list != null && rows.isEmpty() && enabled) {
                item {
                    Text(
                        if (list.isEmpty()) "Nothing waiting. Requests from your messages show up here." else "Nothing for you right now.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (aiFilter && rows.isNotEmpty()) {
                item { Text("For you", style = MaterialTheme.typography.titleMedium) }
            }
            // One key for both looks of a row, apart from the sections below, where "Not for me" puts the same item.
            items(rows, key = { "for-you:${it.item.id}" }) { row ->
                val item = row.item
                if (row is ReviewRow.Handled) {
                    HandledCard(
                        row.handled,
                        onDay = { day ->
                            handle(row.handled) { row.handled.copy(task = watcher.actions.setDay(checkNotNull(row.handled.task), day) ?: row.handled.task) }
                        },
                        onUndo = { undo(row.handled) },
                    )
                } else RequestCard(
                    item,
                    appName = watcher.appLabel(item.packageName),
                    onTask = { makeTask(item) },
                    onDone = { done(item) },
                    onNotForMe = { notForMe(item) },
                )
            }
            if (sections.unsorted.isNotEmpty()) {
                item {
                    SectionToggle("Not sorted yet (${sections.unsorted.size})", showUnsorted) { showUnsorted = !showUnsorted }
                }
                if (showUnsorted) {
                    items(sections.unsorted, key = { it.id }) { item ->
                        SmallCard(item, watcher.appLabel(item.packageName), "For me") { forMe(item) }
                    }
                }
            }
            if (sections.conversation.isNotEmpty()) {
                item {
                    SectionToggle("Just conversation (${sections.conversation.size})", showConversation) { showConversation = !showConversation }
                }
                if (showConversation) {
                    items(sections.conversation, key = { it.id }) { item ->
                        SmallCard(item, watcher.appLabel(item.packageName), "For me") { forMe(item) }
                    }
                }
            }
        }
    }

    if (confirmFilter) {
        AiFilterDialog(
            onConfirm = {
                confirmFilter = false
                scope.launch { watcher.setAiFilter(true); aiFilter = true }
            },
            onDismiss = { confirmFilter = false },
        )
    }
}

/** The plain explanation before the AI filter goes on (shared with the settings screen). */
@Composable
internal fun AiFilterDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Let Gemma sort your messages?") },
        text = {
            Text(
                "Gemma reads the messages from your allowed apps and puts each under \"For you\" (someone asks " +
                    "you something, or a plan or task for you) or \"Just conversation\".\n\n" +
                    "To do that, Trace keeps every message from those apps for up to 2 days, not only the requests. " +
                    "They stay on this phone in the watcher's own list, are never backed up, and are deleted when " +
                    "you turn this off.\n\n" +
                    "Gemma sorts right before the evening reminder (on the charger, or with at least ${FilterRules.MIN_BATTERY} % " +
                    "battery), and while the phone is charging. At other times, tap \"Sort now\". Gemma can be wrong: tap \"Not for me\" or \"For me\" to fix it.",
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Turn on") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

@Composable
private fun OfferCard(onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New: AI filter", style = MaterialTheme.typography.titleSmall)
            Text(
                "Gemma can sort your messages into \"For you\" and \"Just conversation\", and suggest a to-do for each request. " +
                    "It runs on this phone, right before the evening reminder and while charging.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onTurnOn) { Text("Turn on") }
                TextButton(onClick = onNotNow) { Text("Not now") }
            }
        }
    }
}

@Composable
private fun FilterStatus(progress: AiFilter.Progress?, unsorted: Int, gemmaInstalled: Boolean, message: String?, onSortNow: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            progress != null -> Text(
                "Gemma is sorting… ${progress.done} of ${progress.total}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            !gemmaInstalled -> Text(
                "The AI filter needs Gemma: import it in ⋮ → Models. Until then the rules decide.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            unsorted > 0 -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Gemma sorts these before the evening reminder, or on the charger. Now uses some battery.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onSortNow) { Text("Sort now") }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun SectionToggle(title: String, open: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text((if (open) "▾ " else "▸ ") + title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
    }
}

private fun whoOf(item: RequestItem) =
    if (item.conversation.isNotBlank() && item.conversation != item.sender) "${item.sender} in ${item.conversation}" else item.sender

/** A collapsed-section item: who, the message, Gemma's reason, and one button to move it. */
@Composable
private fun SmallCard(item: RequestItem, appName: String, button: String, onMove: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${whoOf(item)} · $appName · ${formatDateTime(item.receivedAt)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(item.text, style = MaterialTheme.typography.bodyMedium)
            item.aiReason?.let { Text("Gemma: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            TextButton(onClick = onMove) { Text(button) }
        }
    }
}

@Composable
private fun RequestCard(
    item: RequestItem,
    appName: String,
    onTask: () -> Unit,
    onDone: () -> Unit,
    onNotForMe: () -> Unit,
) {
    val kind = if (item.ruleCaught) runCatching { RequestDetector.Kind.valueOf(item.kind) }.getOrDefault(RequestDetector.Kind.TASK) else null
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = {}, label = { Text(kind?.label ?: "Gemma") })
                Text(
                    "${whoOf(item)} · $appName · ${formatDateTime(item.receivedAt)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(item.text, style = MaterialTheme.typography.bodyLarge)
            item.aiTodo?.let { Text("To do: $it", style = MaterialTheme.typography.titleSmall) }
            item.aiReason?.let { Text("Gemma: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onTask) { Text("Make task") }
                OutlinedButton(onClick = onDone) { Text("Done") }
                TextButton(onClick = onNotForMe) { Text("Not for me") }
            }
        }
    }
}

@Composable
internal fun InfoCard(text: String, button: Pair<String, () -> Unit>? = null, isWarning: Boolean = false) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            button?.let { (label, onClick) -> OutlinedButton(onClick = onClick) { Text(label) } }
        }
    }
}
