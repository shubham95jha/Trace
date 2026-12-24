package app.trace.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.trace.android.checklist.Checklist

/**
 * A note's text while reading, with each "[ ] " line drawn as a tappable box (decision 332). Ticking
 * calls [onToggle] with the position of the box's mark in [text]. Tapping the words edits at that spot,
 * like any other text on this screen ([onTapAt]). Text without boxes is exactly the plain TappableText.
 */
@Composable
internal fun ChecklistBody(
    text: String,
    style: TextStyle,
    onTapAt: (Int) -> Unit,
    onToggle: (Int) -> Unit,
    landing: NoteLanding? = null, // what was found in the text (decision 851)
    onLanded: () -> Unit = {},
) {
    val segments = remember(text) { segments(text) }
    if (segments.none { it is Segment.Item }) {
        TappableText(text, style, onTapAt, landing = landing, onLanded = onLanded)
        return
    }
    // A ticked item: greyed and struck through, as in Keep.
    val tickedStyle = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)
    Column(modifier = Modifier.fillMaxWidth()) {
        for (segment in segments) {
            // `when (segment)` with `is`: Java's instanceof check plus a cast, in one step.
            when (segment) {
                is Segment.Plain -> TappableText(
                    text.substring(segment.start, segment.end), style, onTapAt = { onTapAt(segment.start + it) },
                    landing = landing?.within(segment.start, segment.end), onLanded = onLanded,
                )
                is Segment.Item -> {
                    val box = segment.box
                    val words = text.substring(box.itemStart, segment.end)
                    Row(verticalAlignment = Alignment.Top) {
                        Checkbox(
                            checked = box.checked,
                            onCheckedChange = { onToggle(box.mark) },
                            // TalkBack: "milk, checkbox, not checked" instead of a nameless box.
                            modifier = Modifier.semantics { contentDescription = words.ifBlank { "Empty item" } },
                        )
                        // top = 12 dp: the first line of words sits level with the box (it's centred in 48 dp).
                        TappableText(
                            words,
                            if (box.checked) tickedStyle else style,
                            onTapAt = { onTapAt(box.itemStart + it) },
                            modifier = Modifier.padding(top = 12.dp),
                            landing = landing?.within(box.itemStart, segment.end),
                            onLanded = onLanded,
                        )
                    }
                }
            }
        }
    }
}

/** The note's text cut into runs of ordinary lines and box lines (positions in the text). */
private sealed interface Segment {
    data class Plain(val start: Int, val end: Int) : Segment
    data class Item(val box: Checklist.Box, val end: Int) : Segment
}

private fun segments(text: String): List<Segment> {
    val result = ArrayList<Segment>()
    var runStart = -1
    var runEnd = -1
    for (line in Checklist.lines(text)) {
        val box = line.box
        if (box == null) {
            if (runStart < 0) runStart = line.start
            runEnd = line.end
        } else {
            if (runStart >= 0) result.add(Segment.Plain(runStart, runEnd))
            runStart = -1
            result.add(Segment.Item(box, line.end))
        }
    }
    if (runStart >= 0) result.add(Segment.Plain(runStart, runEnd))
    return result
}

/** The editor's checkbox button: makes the cursor's line (or the selected lines) a box line, or not. */
internal fun toggleChecklist(value: TextFieldValue): TextFieldValue {
    val edit = Checklist.toggleBoxes(value.text, value.selection.start, value.selection.end)
    return TextFieldValue(edit.text, TextRange(edit.selectionStart, edit.selectionEnd))
}

/** Every change typed in the editor passes here: Enter on a box line starts the next box (Keep-style). */
internal fun continueChecklist(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    val edit = Checklist.afterEnter(
        old.text, old.selection.start, old.selection.end,
        new.text, new.selection.start, new.selection.end,
    ) ?: return new
    return TextFieldValue(edit.text, TextRange(edit.selectionStart, edit.selectionEnd))
}

/**
 * The notes list's title or preview: boxes shown as ☐ / ☑, ticked items struck through in [tickedColor],
 * and the search [words] marked (highlightMatches runs on the shown text, so its marks line up).
 */
@Composable
internal fun checklistRowText(text: String, words: List<String>, tickedColor: Color): AnnotatedString {
    val shown = Checklist.forDisplay(text)
    val marked = highlightMatches(shown, words)
    val ticked = Checklist.tickedRanges(shown)
    if (ticked.isEmpty()) return marked
    return buildAnnotatedString {
        append(marked)
        for (range in ticked) {
            addStyle(SpanStyle(color = tickedColor, textDecoration = TextDecoration.LineThrough), range.first, range.last + 1)
        }
    }
}
