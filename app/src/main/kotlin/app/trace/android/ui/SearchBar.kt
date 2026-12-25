package app.trace.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.trace.android.R

/**
 * The notes screen's title bar while searching: ←, the search box, and ✕
 * to clear it. Replaces the normal title bar (see NotesScreen's topBar).
 *
 * - Opens with the keyboard up, ready to type.
 * - Typing filters the list (the ViewModel waits for a short pause first).
 * - ✕ empties the box but keeps searching (keyboard stays); ← or the back
 *   gesture closes the search and shows every note again.
 *
 * Stateless: it shows [query] and reports changes through [onQueryChange].
 * The ViewModel owns the text, so a search survives screen rotation.
 */
@Composable
fun SearchBar(query: String, onQueryChange: (String) -> Unit, onClose: () -> Unit, backCloses: Boolean = true, below: @Composable () -> Unit = {}) {
    // A handle to move keyboard focus into the text field from code.
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Runs once when the bar appears: focus the field, which opens the keyboard.
    // (LaunchedEffect(Unit): the key never changes, so it never runs again
    // while the bar stays on screen.) Only for a fresh, empty search: coming
    // back from a note to existing results shouldn't cover them with the keyboard.
    LaunchedEffect(Unit) { if (query.isEmpty()) focusRequester.requestFocus() }

    // While searching, back closes the search instead of leaving the app.
    // If the keyboard is open, the first back only closes the keyboard
    // (Android handles that before us); the next one closes the search.
    // Not while results are ticked ([backCloses]): then back clears the ticks first (decision 646). Said here,
    // because of several back handlers the newest one wins, and this one comes with the search.
    BackHandler(enabled = backCloses, onBack = onClose)

    Surface {
      // [below]: the filter chips (decision 460), under the box, inside the same bar.
      androidx.compose.foundation.layout.Column(Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
        // New look (decision 616): the box is a 56 dp pill in a raised container colour, ← and ✕ inside it.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .heightIn(min = 56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Close search")
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                singleLine = true,
                textStyle = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                // The keyboard's Enter key shows a magnifying glass. The list already
                // updates as you type, so it just hides the keyboard to show more results.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                // decorationBox draws around the editable text; here it only adds
                // the grey "Search notes" hint while the box is empty.
                decorationBox = { innerTextField ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                "Search notes",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = {
                    onQueryChange("")
                    focusRequester.requestFocus() // keep typing straight away
                }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear search")
                }
            }
        }
        below()
      }
    }
}

/**
 * Takes the place of the note input at the bottom while searching: an empty
 * strip as tall as the gesture bar, or the keyboard when it's open. The
 * Scaffold then knows to keep the last results above the keyboard.
 */
@Composable
fun SearchBottomSpacer() {
    Spacer(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
    )
}
