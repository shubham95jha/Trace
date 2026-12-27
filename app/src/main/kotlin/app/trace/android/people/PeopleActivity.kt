@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.people

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import app.trace.android.data.NoteType
import app.trace.android.ui.theme.GroupedRow
import app.trace.android.ui.theme.KindShapeIcon
import app.trace.android.ui.theme.ShapedLetter
import app.trace.android.ui.theme.TraceLargeTopBar
import app.trace.android.ui.theme.TraceLoading
import app.trace.android.ui.theme.TraceTopBar
import app.trace.android.ui.theme.speakerColours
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
import app.trace.android.ui.AfterOpenNote
import app.trace.android.ui.OpenAt
import app.trace.android.ui.openNote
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
            AfterOpenNote {
                if (personId == null) PeopleList(conversations, onBack = ::finish) else PersonPage(conversations, personId, onBack = ::finish)
            }
        }
    }
}

/** A person's colour: one of the speaker colours, steady for each person (decision 611). */
@Composable
private fun personColours(id: Long) = speakerColours((id.mod(5L) + 1).toInt())

@Composable
private fun PeopleList(conversations: Conversations, onBack: () -> Unit) {
    val context = LocalContext.current
    val people by remember { conversations.observePeople() }.collectAsStateWithLifecycle(initialValue = null)
    val now = remember { ZonedDateTime.now() }
    Scaffold(topBar = { TraceTopBar("People", onBack = onBack) }) { padding ->
        // Drawn once its rows are there: an empty list first would lose your place after turning (decision 992).
        val list = people ?: return@Scaffold
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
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
            // One group of rows (new look), each with the person's initial in a cookie shape.
            itemsIndexed(list, key = { _, p -> p.id }) { i, p ->
                GroupedRow(i, list.size, onClick = { openPeople(context, p.id) }) {
                    val colours = personColours(p.id)
                    ShapedLetter(p.name.take(1).uppercase(), colours.container, colours.content)
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleMediumEmphasized)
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
}

@Composable
private fun PersonPage(conversations: Conversations, personId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val person by remember(personId) { conversations.observePerson(personId) }.collectAsStateWithLifecycle(initialValue = null)
    val loadedTalks by remember(personId) { conversations.observeConversationsOf(personId) }.collectAsStateWithLifecycle(initialValue = null)
    val talks = loadedTalks.orEmpty()
    val lines by remember(personId) { conversations.observeLinesOf(personId) }.collectAsStateWithLifecycle(initialValue = emptyMap())
    var mentions by remember { mutableStateOf<List<Note>?>(null) }
    val name = person?.name
    LaunchedEffect(name) { mentions = name?.let { conversations.notesMentioning(personId, it) } }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val now = remember { ZonedDateTime.now() }

    // A large title (the name) that shrinks into a normal bar as you scroll (decision 618).
    val barScroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val total = lines.values.sum()
    Scaffold(
        modifier = Modifier.nestedScroll(barScroll.nestedScrollConnection),
        topBar = {
            TraceLargeTopBar(
                title = name.orEmpty(),
                onBack = onBack,
                scrollBehavior = barScroll,
                subtitle = "${talks.size} conversation${if (talks.size == 1) "" else "s"} · $total line${if (total == 1) "" else "s"}",
                actions = {
                    if (person != null) {
                        FilledTonalButton(onClick = { renaming = true }, shapes = ButtonDefaults.shapes(), modifier = Modifier.padding(end = 8.dp)) { Text("Rename") }
                    }
                },
            )
        },
    ) { padding ->
        // Drawn once its rows are there: an empty list first would lose your place after turning (decision 992).
        if (loadedTalks == null) return@Scaffold
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
            item {
                SectionLabel("Conversations", Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp))
            }
            itemsIndexed(talks, key = { _, it -> "c${it.id}" }) { i, note ->
                GroupedRow(i, talks.size, onClick = { openNote(context, note) }) {
                    KindShapeIcon(NoteType.CONVERSATION)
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
                SectionLabel("Notes that mention ${name.orEmpty()}", Modifier.padding(start = 12.dp, top = 20.dp, bottom = 8.dp))
                when {
                    mentions == null -> Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TraceLoading(size = 32.dp)
                        Text("Looking…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
                    }
                    mentions!!.isEmpty() -> Text(
                        "None. Notes that say \"${name.orEmpty()}\" will show here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val found = mentions.orEmpty()
            itemsIndexed(found, key = { _, it -> "n${it.id}" }) { i, note ->
                GroupedRow(i, found.size, onClick = { openNote(context, note, name?.let { OpenAt(words = listOf(it)) }) }) {
                    KindShapeIcon(note.type)
                    Column(Modifier.weight(1f)) {
                    val row = rowText(note)
                    Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (row.preview.isNotBlank()) {
                        Text(row.preview, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(formatShortDate(note.createdAt, now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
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
                Column(Modifier.verticalScroll(rememberScrollState())) {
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
