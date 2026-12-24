package app.trace.android.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.search.KeywordSearch
import app.trace.android.search.LooseRoman

/**
 * Which lines of one conversation have the words typed in "Find" (decision 852). The same matching as the search on
 * home: "tamatar" finds टमाटर. Made once per transcript ([lines]), because working out the loose spelling of a few
 * hundred lines for each letter typed would be slow. Pure Kotlin: FindInLinesTest.
 */
class FindInLines(private val lines: List<String>) {
    private val keys by lazy { lines.map(LooseRoman::key) }

    /** The lines (by position) with every word of [query]; none for an empty box. */
    fun matches(query: String): List<Int> {
        val words = KeywordSearch.words(query)
        if (words.isEmpty()) return emptyList()
        val loose = words.map { LooseRoman.queryKeys(listOf(it)).firstOrNull() }
        return lines.indices.filter { i ->
            words.indices.all { w ->
                lines[i].contains(words[w], ignoreCase = true) || loose[w]?.let { LooseRoman.contains(keys[i], it) } == true
            }
        }
    }

    companion object {
        /** Where a new search starts: the first match from line [from] on, else the first of all. */
        fun start(matches: List<Int>, from: Int): Int? = matches.firstOrNull { it >= from } ?: matches.firstOrNull()

        /** The next match after line [at] ([forward]) or the one before it, round and round. */
        fun step(matches: List<Int>, at: Int, forward: Boolean): Int? =
            if (forward) matches.firstOrNull { it > at } ?: matches.firstOrNull()
            else matches.lastOrNull { it < at } ?: matches.lastOrNull()

        /** "2 of 7", "No matches", or nothing while the box is empty. */
        fun label(query: String, matches: List<Int>, at: Int?): String = when {
            query.isBlank() -> ""
            matches.isEmpty() -> "No matches"
            else -> "${matches.indexOf(at) + 1} of ${matches.size}"
        }
    }
}

/** The bar that takes the title bar's place while finding: ← closes it, the arrows go to the line before and after. */
@Composable
internal fun FindBar(query: String, label: String, canStep: Boolean, onChange: (String) -> Unit, onStep: (forward: Boolean) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    // The keyboard opens with the bar, but not again after a rotation with words already in it.
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    BackHandler(onBack = onClose)
    val style = MaterialTheme.typography.titleMedium
    Surface {
        Row(
            Modifier
                .windowInsetsPadding(WindowInsets.statusBars)
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .heightIn(min = 56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Close find") }
            BasicTextField(
                value = query,
                onValueChange = onChange,
                modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Find in this conversation" },
                singleLine = true,
                textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                // Enter goes to the next one, as in a browser.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onStep(true) }),
                decorationBox = { field ->
                    Box {
                        if (query.isEmpty()) Text("Find in this conversation", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        field()
                    }
                },
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            // The back arrow, turned: up and down.
            IconButton(onClick = { onStep(false) }, enabled = canStep) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Previous match", Modifier.rotate(90f))
            }
            IconButton(onClick = { onStep(true) }, enabled = canStep) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Next match", Modifier.rotate(-90f))
            }
        }
    }
}
