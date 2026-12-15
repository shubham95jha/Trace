package app.trace.android.people

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.conversation.Conversations
import app.trace.android.data.Note
import app.trace.android.data.Person
import app.trace.android.lock.setLockedContent
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.conversationTitle
import app.trace.android.ui.detail.openRelatedNote
import app.trace.android.ui.formatShortDate
import app.trace.android.ui.rowText
import app.trace.android.voice.formatDuration
import java.time.ZonedDateTime
import kotlinx.coroutines.launch

/** Opens the People list (home ⋮ → People), or one person's page with [personId]. */
fun openPeople(context: Context, personId: Long? = null) {
    context.startActivity(Intent(context, PeopleActivity::class.java).apply { personId?.let { putExtra(EXTRA_PERSON, it) } })
}

private const val EXTRA_PERSON = "personId"

/**
 * People (decision 394): everyone you named in a conversation, A to Z, and a plain page per person:
 * their conversations (newest first, with how many lines they say in each) and the notes that mention
 * their name. Only what the database already holds: no AI, nothing slow.
 */
class PeopleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val conversations = (application as TraceApplication).conversations
        val personId = intent.getLongExtra(EXTRA_PERSON, -1L).takeIf { it >= 0 }
        setLockedContent {
            if (personId == null) PeopleList(conversations, onBack = ::finish) else PersonPage(conversations, personId, onBack = ::finish)
        }
    }
}

@Composable
private fun Bar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Surface {
        Row(
            modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            actions()
        }
    }
}

@Composable
private fun PeopleList(conversations: Conversations, onBack: () -> Unit) {
    val context = LocalContext.current
    val people by remember { conversations.observePeople() }.collectAsStateWithLifecycle(initialValue = null)
    val now = remember { ZonedDateTime.now() }
    Scaffold(topBar = { Bar("People", onBack) }) { padding ->
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
            val list = people ?: return@LazyColumn
            if (list.isEmpty()) {
                item {
                    Text(
                        "Nobody yet. In a conversation, tap a speaker's name (\"Speaker 2\") and give them a name: they appear here, " +
                            "with every conversation you name them in.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(list, key = { it.id }) { p ->
                Column(Modifier.fillMaxWidth().clickable { openPeople(context, p.id) }.padding(vertical = 10.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${p.conversations} conversation${if (p.conversations == 1) "" else "s"}" +
                            (p.lastAt?.let { " · last ${formatShortDate(it, now)}" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonPage(conversations: Conversations, personId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val person by remember(personId) { conversations.observePerson(personId) }.collectAsStateWithLifecycle(initialValue = null)
    val talks by remember(personId) { conversations.observeConversationsOf(personId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val lines by remember(personId) { conversations.observeLinesOf(personId) }.collectAsStateWithLifecycle(initialValue = emptyMap())
    var mentions by remember { mutableStateOf<List<Note>?>(null) }
    val name = person?.name
    LaunchedEffect(name) { mentions = name?.let { conversations.notesMentioning(personId, it) } }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val now = remember { ZonedDateTime.now() }

    Scaffold(
        topBar = {
            Bar(name.orEmpty(), onBack) {
                if (person != null) TextButton(onClick = { renaming = true }) { Text("Rename") }
            }
        },
    ) { padding ->
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
            item {
                val total = lines.values.sum()
                Text(
                    "${talks.size} conversation${if (talks.size == 1) "" else "s"} · $total line${if (total == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SectionLabel("Conversations", Modifier.padding(top = 16.dp))
            }
            items(talks, key = { "c${it.id}" }) { note ->
                Row(Modifier.fillMaxWidth().clickable { openRelatedNote(context, note, fromOutsideMain = true) }.padding(vertical = 8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(conversationTitle(note), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val n = lines[note.id] ?: 0
                        Text(
                            "${formatShortDate(note.createdAt, now)} · ${formatDuration(note.audioDurationMs ?: 0)} · $n line${if (n == 1) "" else "s"} by ${name.orEmpty()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                SectionLabel("Notes that mention ${name.orEmpty()}", Modifier.padding(top = 16.dp))
                when {
                    mentions == null -> Text("Looking…", style = MaterialTheme.typography.bodyMedium)
                    mentions!!.isEmpty() -> Text(
                        "None. Notes that say \"${name.orEmpty()}\" will show here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(mentions.orEmpty(), key = { "n${it.id}" }) { note ->
                Column(Modifier.fillMaxWidth().clickable { openRelatedNote(context, note, fromOutsideMain = true) }.padding(vertical = 8.dp)) {
                    val row = rowText(note)
                    Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (row.preview.isNotBlank()) {
                        Text(row.preview, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(formatShortDate(note.createdAt, now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { Spacer(Modifier.padding(8.dp)) }
        }
    }

    if (renaming && person != null) {
        var text by rememberSaveable { mutableStateOf(person!!.name) }
        var refused by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename ${person!!.name}") },
            text = {
                Column {
                    OutlinedTextField(value = text, onValueChange = { text = it.take(Person.MAX_NAME); refused = false }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(
                        if (refused) "Someone else already has that name. To join two people, rename the speaker in the conversation instead."
                        else "Changes the name in all ${talks.size} conversation${if (talks.size == 1) "" else "s"}, their text and summaries.",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (refused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank() && text.trim() != person!!.name, onClick = {
                    scope.launch { if (conversations.renamePerson(personId, text)) renaming = false else refused = true }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}
