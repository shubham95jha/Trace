package app.trace.android.conversation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import app.trace.android.correction.LineDiff
import kotlinx.coroutines.CancellationException
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.correction.FixContext
import app.trace.android.correction.LineCorrection
import app.trace.android.data.Fix
import app.trace.android.lock.setLockedContent
import kotlinx.coroutines.launch

/** Opens "My fixes" (from a conversation's ⋮ menu). */
fun openFixList(context: Context) {
    context.startActivity(Intent(context, FixListActivity::class.java))
}

/**
 * "My fixes": everything your corrections taught (decision 163). Each entry
 * says what the model writes, what you corrected it to, and whether Trace
 * fixes it by itself. You can switch an entry between automatic and
 * suggestion-only, or delete it. Deleting or switching redoes every
 * conversation's automatic fixes at once (decision 171). "Always fix this"
 * first shows what it would change (decision 173). A one-word fix on a real word
 * says it only applies next to the words you corrected it with (decision 510).
 */
class FixListActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val conversations = (application as TraceApplication).conversations
        setLockedContent { FixListScreen(conversations, onBack = ::finish) }
    }
}

@Composable
private fun FixListScreen(conversations: Conversations, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val fixes by remember { conversations.observeFixes() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var always by remember { mutableStateOf<AlwaysFixAsk?>(null) }
    always?.let { a ->
        AlwaysFixDialog(a, conversations::previewAlways, onConfirm = { p -> always = null; scope.launch { conversations.setFixMode(p.fixId, p.mode) } }, onDismiss = { always = null })
    }
    // Which fixes wait for the words they were learned with (decision 510), worked out again when the list changes.
    val context by produceState(FixContext.NONE, fixes) { value = conversations.fixContext() }
    Scaffold(
        topBar = {
            Surface {
                Row(
                    modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
                    Text("My fixes", style = MaterialTheme.typography.titleLarge)
                }
            }
        },
    ) { padding ->
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 8.dp)) {
            item {
                Text(
                    if (fixes.isEmpty()) "Nothing yet. Long-press a line in a conversation and choose Correct: what you change is remembered here."
                    else "What the model writes → what you corrected it to. Automatic fixes go into new transcripts by themselves.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            items(fixes, key = { it.id }) { f ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text("${f.fromText} → ${f.toText}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    // An automatic fix on an everyday word is paused until you confirm it (decision 326).
                    val paused = LineCorrection.paused(f)
                    val onlyNear = !paused && context.onlyInContext(f)
                    Text(
                        when {
                            paused -> "Everyday word: paused until you confirm. Check every line it would change with Confirm."
                            onlyNear -> onlyNearText(f.fromText, context.contextWords(f), context.keptByYou(f), context.otherLines(f))
                            f.mode == Fix.ALWAYS -> "Always fixed"
                            f.mode == Fix.EVERYWHERE -> "Fixed everywhere (you confirmed it, though you kept the word in some lines)"
                            f.mode == Fix.AUTO -> "Fixed automatically"
                            else -> "Suggestion only (common word)"
                        } + if (f.timesSeen > 1) " · corrected ${f.timesSeen} times" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (paused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row {
                        when {
                            paused -> TextButton(onClick = { always = AlwaysFixAsk(f.id, f.fromText, f.toText) }) { Text("Confirm (always fix)") }
                            onlyNear -> {
                                TextButton(onClick = { always = AlwaysFixAsk(f.id, f.fromText, f.toText) }) { Text("Fix everywhere") }
                                TextButton(onClick = { scope.launch { conversations.setFixMode(f.id, Fix.SUGGEST) } }) { Text("Only suggest") }
                            }
                            f.applies -> TextButton(onClick = { scope.launch { conversations.setFixMode(f.id, Fix.SUGGEST) } }) { Text("Only suggest") }
                            else -> TextButton(onClick = { always = AlwaysFixAsk(f.id, f.fromText, f.toText) }) { Text("Always fix this") }
                        }
                        TextButton(onClick = { scope.launch { conversations.deleteFix(f.id) } }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

/** "Always fix this" was tapped for this fix: the dialog opens at once with what is already known (decision 564). */
internal data class AlwaysFixAsk(val fixId: Long, val fromText: String, val toText: String)

/**
 * Before "Always fix this" changes anything (decision 173): how many lines in
 * how many conversations it would change, and some of them as they'd read.
 * "subah → Subhash" shows "Subhash Subhash" here, before it happens.
 *
 * It opens as soon as the button is tapped (decision 564): finding the lines reads every conversation and took a
 * few seconds, during which the button seemed to do nothing. Meanwhile it says it's looking, and the confirm
 * button waits. In each line the old word is struck through and the new one highlighted (decision 565).
 */
@Composable
internal fun AlwaysFixDialog(
    ask: AlwaysFixAsk,
    load: suspend (Long) -> Conversations.FixPreview?,
    onConfirm: (Conversations.FixPreview) -> Unit,
    onDismiss: () -> Unit,
) {
    var preview by remember(ask.fixId) { mutableStateOf<Conversations.FixPreview?>(null) }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(ask.fixId) {
        // Null: the fix was deleted meanwhile. A failure closes the dialog too; nothing was changed.
        val p = try { load(ask.fixId) } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            Log.w("Trace", "Always-fix preview failed", t); null
        }
        if (p == null) dismiss() else preview = p
    }
    val oldStyle = SpanStyle(textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.error)
    val newStyle = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer, background = MaterialTheme.colorScheme.primaryContainer)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Always fix \"${ask.fromText}\" → \"${ask.toText}\"?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val p = preview
                if (p == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Finding the lines it would change…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
                    }
                    return@Column
                }
                Text(
                    if (p.lines == 0) "It changes no other lines now; it will fix new transcripts."
                    else "This changes ${p.lines} line${if (p.lines == 1) "" else "s"} in " +
                        "${p.conversations} conversation${if (p.conversations == 1) "" else "s"}. Check they read right:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (p.everyday && p.lines > 0) {
                    Text(
                        (if (p.kept > 0) "You kept \"${p.fromText}\" as it is in ${p.kept} of your lines, so it's also a real word"
                        else "\"${p.fromText}\" is an everyday word") + ", so every line is listed. If any of them means something else, cancel.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (p.samples.isNotEmpty()) {
                    Text(
                        buildAnnotatedString {
                            withStyle(oldStyle) { append(p.fromText) }
                            append(" is the word now, ")
                            withStyle(newStyle) { append(p.toText) }
                            append(" what it becomes.")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                p.samples.forEach { pieces ->
                    Text(
                        buildAnnotatedString {
                            append("• ")
                            pieces.forEachIndexed { i, piece ->
                                if (i > 0) append(" ")
                                when (piece.kind) {
                                    LineDiff.Kind.SAME -> append(piece.text)
                                    LineDiff.Kind.OLD -> withStyle(oldStyle) { append(piece.text) }
                                    LineDiff.Kind.NEW -> withStyle(newStyle) { append(piece.text) }
                                }
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (p.lines > p.samples.size) {
                    Text("…and ${p.lines - p.samples.size} more.", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 6.dp))
                }
                Text(
                    "Lines you corrected yourself are never changed. You can undo this in My fixes.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            val p = preview
            TextButton(onClick = { p?.let(onConfirm) }, enabled = p != null) {
                Text(if (p == null || p.lines == 0) "Always fix" else "Fix ${p.lines} lines")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
