package app.trace.android.capture

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.capture.CaptureViewModel.State
import app.trace.android.data.Note
import kotlinx.coroutines.delay

/** How long the "Saved" card stays before closing by itself. */
private const val AUTO_CLOSE_MILLIS = 5_000L

/**
 * The whole popup: an invisible full-screen layer (tap = close) with a card
 * at the bottom, above the gesture bar and the keyboard.
 */
@Composable
fun CaptureScreen(
    state: State,
    draft: TextFieldValue,
    onDraftChange: (TextFieldValue) -> Unit,
    onUndo: () -> Unit,
    onEdit: () -> Unit,
    onClose: () -> Unit,
) {
    // Back closes the popup the same way a tap outside does (saving an edit).
    BackHandler(onBack = onClose)

    Box(modifier = Modifier.fillMaxSize()) {
        // Everything outside the card. Taps here close the popup. No ripple
        // (indication = null): the area is invisible, so nothing should flash.
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = null, indication = null, onClickLabel = "Close", onClick = onClose),
        )
        // Drawn after the Spacer = on top of it, so taps on the card stay on the card.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(16.dp),
        ) {
            when (state) {
                is State.Saved -> SavedCard(note = state.note, onUndo = onUndo, onEdit = onEdit, onTimeout = onClose)
                is State.Editing -> EditCard(draft = draft, onDraftChange = onDraftChange, onDone = onClose)
                // Saving / Closing / Finished: nothing to show (each lasts milliseconds).
                else -> Unit
            }
        }
    }
}

/**
 * The card both states use. It floats over whatever app you were in, so it
 * takes the theme's most raised surface colour plus a shadow: the default
 * card colour nearly vanishes over a dark app in dark mode.
 * `content: @Composable ColumnScope.() -> Unit` = the UI passed in the braces.
 */
@Composable
private fun PopupCard(content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp),
        content = content,
    )
}

@Composable
private fun SavedCard(note: Note, onUndo: () -> Unit, onEdit: () -> Unit, onTimeout: () -> Unit) {
    // Close by itself after 5 s, or longer if the phone's accessibility
    // setting "Time to take action" asks for more. LaunchedEffect(Unit) runs
    // once when this card appears and is cancelled when it disappears (Edit).
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(Unit) {
        val millis = accessibility?.calculateRecommendedTimeoutMillis(
            AUTO_CLOSE_MILLIS,
            containsIcons = true,
            containsText = true,
            containsControls = true,
        ) ?: AUTO_CLOSE_MILLIS // `?:` ("Elvis") = use the right side if the left is null
        delay(millis)
        onTimeout()
    }

    PopupCard {
        Column(modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_check_circle),
                    contentDescription = null, // decorative: the text says it
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "Saved to ${stringResource(R.string.app_name)}",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = note.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 8.dp),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onUndo) { Text("Undo") }
                TextButton(onClick = onEdit) { Text("Edit") }
            }
        }
    }
}

@Composable
private fun EditCard(draft: TextFieldValue, onDraftChange: (TextFieldValue) -> Unit, onDone: () -> Unit) {
    // Put the cursor in the box (which also opens the keyboard) as soon as
    // the card appears. A FocusRequester is a handle to "focus this field".
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    PopupCard {
        Column(modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                // heightIn(max): long shared text scrolls inside the box instead
                // of pushing the card off the top of the screen.
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .focusRequester(focusRequester),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDone) { Text("Done") }
            }
        }
    }
}
