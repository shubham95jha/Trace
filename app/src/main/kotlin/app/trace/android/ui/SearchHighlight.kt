package app.trace.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString

/**
 * [text] with every occurrence of [words] highlighted, for the notes list
 * while searching. With no words it's the plain text.
 *
 * AnnotatedString = a string plus styles on parts of it (like HTML
 * `<mark>` inside a paragraph); Text() accepts it in place of a String.
 * `remember(text, words, ...)` only recomputes it when one of those changes,
 * not at every redraw.
 */
@Composable
fun highlightMatches(text: String, words: List<String>): AnnotatedString = highlightMatches(AnnotatedString(text), words)

/** The same for a text that has styles or links already; they stay. */
@Composable
fun highlightMatches(text: AnnotatedString, words: List<String>): AnnotatedString {
    val background = MaterialTheme.colorScheme.tertiaryContainer
    val foreground = MaterialTheme.colorScheme.onTertiaryContainer
    return remember(text, words, background, foreground) {
        if (words.isEmpty()) return@remember text // return@remember: leave only this lambda
        val style = SpanStyle(background = background, color = foreground)
        buildAnnotatedString {
            append(text)
            // Exact matches plus loose ones (टमाटर for "tamatar", decision 150), merged.
            for (range in Landing.marks(text.text, words)) {
                addStyle(style, start = range.first, end = range.last + 1) // end is exclusive here
            }
        }
    }
}
