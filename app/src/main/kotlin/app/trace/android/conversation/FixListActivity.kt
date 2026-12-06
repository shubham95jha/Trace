package app.trace.android.conversation

import android.content.Context
import android.content.Intent
import android.os.Bundle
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
 * suggestion-only, or delete it. Deleting stops it for new transcripts;
 * lines already fixed keep their text until that conversation is corrected
 * or transcribed again.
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
                    Text(
                        when (f.mode) {
                            Fix.ALWAYS -> "Always fixed"
                            Fix.AUTO -> "Fixed automatically"
                            else -> "Suggestion only (common word)"
                        } + if (f.timesSeen > 1) " · corrected ${f.timesSeen} times" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row {
                        if (f.applies) {
                            TextButton(onClick = { scope.launch { conversations.setFixMode(f.id, Fix.SUGGEST) } }) { Text("Only suggest") }
                        } else {
                            TextButton(onClick = { scope.launch { conversations.setFixMode(f.id, Fix.ALWAYS) } }) { Text("Always fix this") }
                        }
                        TextButton(onClick = { scope.launch { conversations.deleteFix(f.id) } }) { Text("Delete") }
                    }
                }
            }
        }
    }
}
