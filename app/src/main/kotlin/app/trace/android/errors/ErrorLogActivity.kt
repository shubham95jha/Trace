package app.trace.android.errors

import app.trace.android.ui.theme.TraceTopBar
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.trace.android.R
import app.trace.android.lock.setLockedContent
import app.trace.android.ui.shareText
import app.trace.android.ui.clockTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun openErrorLog(context: Context) {
    context.startActivity(Intent(context, ErrorLogActivity::class.java))
}

/**
 * ⋮ → Error log: what went wrong, newest first, in plain words; tap one for its details. "Share" sends the
 * log as text through Android's share sheet; "Clear" empties it. Behind the app lock like every Trace screen,
 * in Trace dev and in the real Trace alike.
 */
class ErrorLogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setLockedContent {
            ErrorLogScreen(onBack = ::finish)
        }
    }
}

@Composable
private fun ErrorLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by ErrorLog.changes.collectAsState()
    // null = still reading the file.
    var entries by remember { mutableStateOf<List<ErrorEntry>?>(null) }
    var sizeBytes by remember { mutableStateOf(0L) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(changes) {
        // Read off the main thread; shown on it.
        val (read, size) = withContext(Dispatchers.IO) { ErrorLog.entries() to (ErrorLog.files()?.sizeBytes() ?: 0L) }
        entries = read
        sizeBytes = size
    }

    Scaffold(
        topBar = {
            TraceTopBar(
                "Error log",
                onBack = onBack,
                actions = {
                    val list = entries.orEmpty()
                    IconButton(
                        enabled = list.isNotEmpty(),
                        onClick = {
                            scope.launch {
                                val text = withContext(Dispatchers.Default) { ErrorLog.shareText(list) }
                                shareText(context, text, "Trace error log")
                            }
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_share), contentDescription = "Share")
                    }
                    IconButton(enabled = list.isNotEmpty(), onClick = { confirmClear = true }) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = "Clear")
                    }
                },
            )
        },
    ) { innerPadding ->
        // Drawn once its rows are there: an empty list first would lose your place after turning (decision 992).
        val list = entries ?: return@Scaffold
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "about") {
                Text(
                    "Crashes, failures and times Android closed Trace, kept on this phone (at most about 1 MB). " +
                        "It holds no note text, transcripts, titles, searches, Ask questions or file names. " +
                        "Share sends it as text to the app you pick." +
                        if (sizeBytes > 0) " Size now: ${kb(sizeBytes)}." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                list.isEmpty() -> item(key = "empty") {
                    Text(
                        "No errors recorded. Trace writes here when something fails or Android closes it.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                // No keys: two entries can share a time and a feature, and a repeated key would crash the list.
                else -> items(list) { entry -> EntryCard(entry) }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the error log?") },
            text = { Text("Every entry is deleted from this phone. New errors are recorded as before.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { withContext(Dispatchers.IO) { ErrorLog.clear() } }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

/** One entry: time and the plain-English line; tapped, its details and stack, selectable for copying. */
@Composable
private fun EntryCard(entry: ErrorEntry) {
    var open by rememberSaveable(entry.time, entry.feature) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(whenText(entry.time), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(entry.what, style = MaterialTheme.typography.titleSmall)
            val detail = listOfNotNull(
                entry.doing?.let { "while $it" },
                entry.error?.substringBefore(':')?.substringAfterLast('.')?.takeIf { entry.kind != ErrorEntry.Kind.EXIT },
                if (entry.repeats > 0) "and ${entry.repeats} more times" else null,
            ).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
            if (open) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                SelectionContainer {
                    Text(
                        entry.toText(),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                    )
                }
            }
        }
    }
}

private val DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** "Today 2:32 pm", "Yesterday 9:05 am", "8 Dec, 11:10 pm". */
private fun whenText(millis: Long): String {
    val zone = ZoneId.systemDefault()
    val time = Instant.ofEpochMilli(millis).atZone(zone)
    val today = LocalDate.now(zone)
    return when (time.toLocalDate()) {
        today -> "Today " + clockTime(time)
        today.minusDays(1) -> "Yesterday " + clockTime(time)
        else -> DATE.format(time) + ", " + clockTime(time)
    }
}

private fun kb(bytes: Long): String = if (bytes < 1024) "$bytes bytes" else "${bytes / 1024} KB"
