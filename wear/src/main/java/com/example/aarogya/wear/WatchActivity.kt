package com.example.aarogya.wear

import android.app.RemoteInput
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.wear.compose.material3.Button
import androidx.wear.input.RemoteInputIntentHelper
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.launch

class WatchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { WatchApp() } }
    }
}

val DEFICIT = Color(0xFF7BD88F)
val SURPLUS = Color(0xFFFFB06B)

@Composable
private fun WatchApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var today by remember { mutableStateOf<Today?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    // Voice or keyboard entry; the text goes to the phone, which logs it and asks Gemini for calories.
    val askFood = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.let { RemoteInput.getResultsFromIntent(it) }?.getCharSequence(FOOD_KEY)?.toString()?.trim()
        if (!text.isNullOrEmpty()) scope.launch {
            status = "Sending “$text”…"
            status = if (PhoneLink.logFood(context, text)) "Logged. Gemini is working out the calories on your phone." else "Phone not reachable. Try again when it's nearby."
        }
    }

    LaunchedEffect(Unit) { today = PhoneLink.load(context); loaded = true }
    // Live updates while the app is open.
    DisposableEffect(Unit) {
        val client = Wearable.getDataClient(context)
        val listener = DataClient.OnDataChangedListener { events ->
            events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == Today.PATH }
                .lastOrNull()?.let { today = Today.from(DataMapItem.fromDataItem(it.dataItem).dataMap) }
        }
        client.addListener(listener)
        onDispose { client.removeListener(listener) }
    }

    val listState = rememberScalingLazyListState()
    AppScaffold {
        ScreenScaffold(scrollState = listState) { padding ->
            ScalingLazyColumn(Modifier.fillMaxWidth(), state = listState, contentPadding = padding) {
                val t = today
                if (t == null) {
                    item { ListHeader { Text("Aarogya") } }
                    item {
                        Text(
                            if (loaded) "Open Aarogya on your phone to sync today's numbers." else "Loading…",
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    return@ScalingLazyColumn
                }
                item { ListHeader { Text(t.dayLabel.ifBlank { "Today" }) } }
                item { Balance(t) }
                item {
                    Button(
                        onClick = { askFood.launch(foodInputIntent()) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Log food") },
                        secondaryLabel = { Text("Speak or type · Gemini") },
                    )
                }
                status?.let { msg -> item { Text(msg, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) } }
                if (t.foods.isNotEmpty()) {
                    item { ListHeader { Text("Today's food · ${t.foods.filter { it.status == "DONE" }.sumOf { it.kcal }} kcal") } }
                    items(t.foods.size) { i -> FoodRow(t.foods[i]) }
                }
                if (t.supplements.isNotEmpty()) {
                    item { ListHeader { Text("Supplements · ${t.supplements.count { it.taken }}/${t.supplements.size}") } }
                    items(t.supplements, key = { it.id }) { s ->
                        SwitchButton(
                            checked = s.taken,
                            onCheckedChange = { on ->
                                // Show it straight away; the phone confirms with its next update.
                                today = t.copy(supplements = t.supplements.map { if (it.id == s.id) it.copy(taken = on) else it })
                                error = null
                                scope.launch {
                                    if (!PhoneLink.setTaken(context, s.id, on)) {
                                        today = t
                                        error = "Phone not reachable"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(s.name, maxLines = 2) },
                            secondaryLabel = { Text(listOf(s.dose, s.time).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 1) },
                        )
                    }
                }
                if (t.trend.any { it.kcalIn > 0 }) {
                    item { ListHeader { Text("Last 7 days") } }
                    item { TrendChart(t.trend) }
                    if (t.trendSummary.isNotBlank()) item {
                        Text(t.trendSummary, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
                    }
                    items(t.trend.size) { i -> TrendRow(t.trend[t.trend.size - 1 - i]) } // newest first
                }
                error?.let { e -> item { Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
            }
        }
    }
}

private const val FOOD_KEY = "food"

private fun foodInputIntent(): Intent = RemoteInputIntentHelper.createActionRemoteInputIntent().also {
    RemoteInputIntentHelper.putRemoteInputsExtra(it, listOf(RemoteInput.Builder(FOOD_KEY).setLabel("What did you eat?").build()))
}

@Composable
private fun FoodRow(f: WatchFood) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
        Text(
            when (f.status) {
                "PENDING" -> "${f.meal} · analysing…"
                "FAILED" -> "${f.meal} · check on phone"
                else -> "${f.meal} · ${f.kcal} kcal"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (f.status == "FAILED") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Calories in per day as bars, coloured by that day's balance (grey when the burn isn't known). */
@Composable
private fun TrendChart(days: List<TrendDay>) {
    val max = (days.maxOfOrNull { maxOf(it.kcalIn, it.kcalOut) } ?: 0L).coerceAtLeast(1L).toFloat()
    val grey = MaterialTheme.colorScheme.outline
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Canvas(Modifier.fillMaxWidth().height(64.dp)) {
            val slot = size.width / days.size
            val bar = slot * 0.55f
            days.forEachIndexed { i, d ->
                val x = i * slot + (slot - bar) / 2
                if (d.kcalOut > 0) { // the day's burn, as a faint line to compare against
                    val y = size.height * (1 - d.kcalOut / max)
                    drawLine(grey, Offset(x - 2, y), Offset(x + bar + 2, y), strokeWidth = 2f)
                }
                val h = size.height * (d.kcalIn / max)
                val color = when (val net = d.net) { null -> grey; else -> if (net <= 0) DEFICIT else SURPLUS }
                drawRoundRect(color, Offset(x, size.height - h), Size(bar, h), CornerRadius(4f, 4f))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            days.forEach { d -> Text(d.label.take(1), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = label, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun TrendRow(d: TrendDay) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(d.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        val net = d.net
        Text(
            when {
                d.kcalIn <= 0 -> "nothing logged"
                net == null -> "in ${"%,d".format(d.kcalIn)}"
                net <= 0 -> "−${"%,d".format(-net)}"
                else -> "+${"%,d".format(net)}"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = when { net == null -> MaterialTheme.colorScheme.onSurfaceVariant; net <= 0 -> DEFICIT; else -> SURPLUS },
        )
    }
}

@Composable
private fun Balance(t: Today) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(t.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            t.value, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold,
            color = when (t.tone) { "DEFICIT" -> DEFICIT; "SURPLUS" -> SURPLUS; else -> MaterialTheme.colorScheme.onSurface },
        )
        Text("kcal", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(t.detail, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (t.sleep.isNotBlank()) Text(t.sleep, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
