package app.trace.android.morning

import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The morning card's part of Settings → "Morning & digest" (decision 707): the card on or off, and the morning notification
 * (off until you turn it on) with its time.
 */
@Composable
fun MorningSettingsSection() {
    val context = LocalContext.current
    val settings = remember { MorningSettings(context) }
    var cardOn by remember { mutableStateOf(settings.cardOn) }
    var notifyOn by remember { mutableStateOf(settings.notifyOn) }
    var time by remember { mutableStateOf(settings.notifyTime) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            Toast.makeText(context, "Notifications are off for Trace, so the morning notification can't show.", Toast.LENGTH_LONG).show()
        }
    }

    fun setCard(value: Boolean) {
        cardOn = value
        settings.cardOn = value
        if (value) settings.hiddenOn = null // turning it on brings it back today too
        MorningCardState.changed()
    }

    fun setNotify(value: Boolean) {
        notifyOn = value
        settings.notifyOn = value
        MorningNotice.apply(context, settings)
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (value && !allowed) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Column {
        Text(
            "Morning card",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            "From 5 am until noon, the top of the home list shows today's tasks, reminders and open boxes from your " +
                "newest list. Worked out by plain code, not Gemma.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CheckRow("Show the morning card", cardOn, ::setCard)
        CheckRow("Morning notification (only when there's something today)", notifyOn, ::setNotify)
        if (notifyOn) {
            TextButton(onClick = {
                TimePickerDialog(context, { _, h, m ->
                    time = LocalTime.of(h, m)
                    settings.notifyTime = time
                    MorningNotice.apply(context, settings)
                }, time.hour, time.minute, DateFormat.is24HourFormat(context)).show()
            }) { Text("At " + time.format(CLOCK).lowercase(Locale.ENGLISH) + " · change") }
            Text(
                "On the lock screen it shows only the counts. With the app lock on, it never names a task.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
