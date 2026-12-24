package app.trace.android.ui

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** [text] with the found words marked as in the search list, on a light tint over the whole sentence (decision 851). */
@Composable
internal fun landingMarks(text: String, landing: NoteLanding?): AnnotatedString {
    val tint = MaterialTheme.colorScheme.surfaceContainerHighest
    val background = MaterialTheme.colorScheme.tertiaryContainer
    val foreground = MaterialTheme.colorScheme.onTertiaryContainer
    return remember(text, landing?.marks, landing?.line, tint, background, foreground) {
        buildAnnotatedString {
            append(text)
            landing?.line?.let { addStyle(SpanStyle(background = tint), it.first, it.last + 1) }
            for (r in landing?.marks.orEmpty()) addStyle(SpanStyle(background = background, color = foreground), r.first, r.last + 1)
        }
    }
}

/**
 * For the Text whose [layout] this is: scrolls the page around it until [NoteLanding.scrollTo] is on screen, then calls
 * [onLanded], after which the caller passes no scrollTo any more.
 */
@Composable
internal fun Modifier.landAt(landing: NoteLanding?, layout: TextLayoutResult?, onLanded: () -> Unit): Modifier {
    val target = landing?.scrollTo
    val requester = remember { BringIntoViewRequester() }
    val shown by rememberUpdatedState(layout)
    val done by rememberUpdatedState(onLanded)
    if (target != null) {
        val above = with(LocalDensity.current) { 96.dp.toPx() }
        val below = with(LocalDensity.current) { 200.dp.toPx() } // clear of the floating toolbar
        LaunchedEffect(target, layout != null) {
            if (layout == null) return@LaunchedEffect
            // For a moment, not once: an image above loads after the text and pushes it down again.
            repeat(TRIES) {
                shown?.takeIf { target <= it.layoutInput.text.length }?.getCursorRect(target)?.let { at ->
                    requester.bringIntoView(Rect(0f, at.top - above, 1f, at.bottom + below))
                }
                delay(PAUSE_MS)
            }
            done()
        }
    }
    return bringIntoViewRequester(requester)
}

private const val TRIES = 8
private const val PAUSE_MS = 150L
