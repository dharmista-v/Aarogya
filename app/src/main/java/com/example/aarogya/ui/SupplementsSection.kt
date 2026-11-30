package com.example.aarogya.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.aarogya.data.AppTime
import com.example.aarogya.data.Supplement
import com.example.aarogya.reminders.ReminderTimes
import com.example.aarogya.reminders.SupplementReminders

/** Supplements with a daily reminder time: add, change the time, switch the reminder off, remove. */
@Composable
fun SupplementsSection(list: List<Supplement>, onSave: (Supplement) -> Unit, onDelete: (Supplement) -> Unit) {
    val context = LocalContext.current
    fun hasPermission() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    var denied by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Supplement?>(null) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        pending?.let { onSave(if (granted) it else it.copy(enabled = false)) }
        pending = null
    }
    /** Saving something with its reminder on asks for notification permission first. */
    fun save(s: Supplement) {
        if (s.enabled && !hasPermission()) { pending = s; askPermission.launch(Manifest.permission.POST_NOTIFICATIONS) } else onSave(s)
    }
    fun pickTime(minutes: Int, onPicked: (Int) -> Unit) =
        TimePickerDialog(context, { _, h, m -> onPicked(h * 60 + m) }, minutes / 60, minutes % 60, false).show()

    var adding by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var dose by rememberSaveable { mutableStateOf("") }
    var time by rememberSaveable { mutableStateOf(9 * 60) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
            if (list.isEmpty() && !adding) {
                Text(
                    "Add your vitamins and supplements with a time. You'll get a reminder with Done and Snooze " +
                        "${SupplementReminders.SNOOZE_MINUTES} min buttons, and the Day screen tracks what you took.",
                    Modifier.padding(top = 4.dp, bottom = 8.dp, end = 8.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
            list.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (s.dose.isNotBlank()) Text(s.dose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton({ pickTime(s.minutes) { save(s.copy(minutes = it)) } }) { Text(ReminderTimes.label(s.minutes)) }
                    Switch(checked = s.enabled, onCheckedChange = { save(s.copy(enabled = it)) })
                    IconButton({ onDelete(s) }) { Icon(Icons.Filled.Close, "Remove ${s.name}", Modifier.size(18.dp)) }
                }
            }
            if (adding) {
                Column(Modifier.padding(top = 8.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Supplement") },
                        placeholder = { Text("Vitamin D3") }, singleLine = true, shape = RoundedCornerShape(16.dp))
                    OutlinedTextField(dose, { dose = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Dose (optional)") },
                        placeholder = { Text("1 capsule, 1000 IU") }, singleLine = true, shape = RoundedCornerShape(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Remind me at", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton({ pickTime(time) { time = it } }, shape = RoundedCornerShape(12.dp)) { Text(ReminderTimes.label(time)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                save(Supplement(name = name.trim(), dose = dose.trim(), minutes = time))
                                name = ""; dose = ""; adding = false
                            },
                            enabled = name.isNotBlank(), shape = RoundedCornerShape(12.dp),
                        ) { Text("Save") }
                        TextButton({ adding = false }) { Text("Cancel") }
                    }
                }
            } else {
                TextButton({ adding = true }) { Text("+ Add supplement") }
            }
            if (list.isNotEmpty() || denied) Text(
                if (denied) "Notifications are blocked. Allow them for Aarogya in Android Settings to get supplement reminders."
                else "Times are in ${AppTime.shortName(AppTime.zone)} time. No reminder if you've already ticked it off today.",
                Modifier.padding(end = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (denied) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
