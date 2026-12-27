package app.trace.android.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.trace.android.ui.theme.ColourSource
import app.trace.android.ui.theme.LookSettings

/**
 * Wallpaper colours or Trace ink (decision 611). The choice takes effect at once, on every screen.
 */
@Composable
internal fun ColoursDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val look = remember { LookSettings.get(context) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Colours") },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                ColourChoice("From your wallpaper", "Follows Android's colours", look.colours == ColourSource.WALLPAPER) {
                    look.chooseColours(ColourSource.WALLPAPER)
                }
                ColourChoice("Trace ink", "Indigo and coral on warm paper", look.colours == ColourSource.INK) {
                    look.chooseColours(ColourSource.INK)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

@Composable
private fun ColourChoice(label: String, hint: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
