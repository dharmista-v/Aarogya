package com.example.aarogya.watch

import android.content.Context
import com.example.aarogya.AarogyaApp
import com.example.aarogya.data.Analyzer
import com.example.aarogya.data.AppTime
import com.example.aarogya.reminders.ReminderTimes
import com.example.aarogya.widget.WidgetBalance
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Sends today's balance and supplements to the Wear OS app over the Wearable Data Layer. The watch
 * app (module `:wear`) reads the same path and keys. Without a paired watch the call simply fails.
 */
object WatchSync {
    const val PATH = "/aarogya/today"
    const val TAKEN_PATH = "/aarogya/supplement-taken"
    const val LOG_FOOD_PATH = "/aarogya/log-food"
    @Volatile private var unavailable = false

    /** Call from a background thread. Worded like the home-screen widget, so both always agree. */
    fun push(context: Context) {
        if (unavailable) return
        val app = context.applicationContext as AarogyaApp
        val today = AppTime.today()
        val balance = WidgetBalance.from(
            Analyzer.analyze(app.store.foods(today), app.store.burns(today), app.prefs.state.value, emptyList(), true, app.store.whoopDay(today))
        )
        val supplements = app.store.supplementDay(today)
        val foods = app.store.foods(today).sortedBy { it.time }
        // Last 7 days, oldest first; days with nothing logged are sent as zeros.
        val settings = app.prefs.state.value
        val totals = app.store.totals(today.minusDays(6), today).associateBy { it.day }
        val week = (6 downTo 0).map { today.minusDays(it.toLong()) }
        val summary = Analyzer.week(totals.values.toList(), settings.restingBurn)
        val req = PutDataMapRequest.create(PATH).apply {
            dataMap.putString("day_label", today.format(DateTimeFormatter.ofPattern("EEE, d MMM")))
            dataMap.putString("label", balance.label)
            dataMap.putString("value", balance.value)
            dataMap.putString("detail", balance.detail)
            dataMap.putString("tone", balance.tone.name)
            dataMap.putString("sleep", app.store.sleepDay(today)?.night?.let { n ->
                "Slept ${com.example.aarogya.data.hoursMinutes(n.asleepMs)}" + (n.performance?.let { " · ${Math.round(it)}%" } ?: "")
            } ?: "")
            dataMap.putLong("updated", System.currentTimeMillis()) // makes every push a change
            dataMap.putLongArray("supp_ids", supplements.map { it.supplement.id }.toLongArray())
            dataMap.putStringArrayList("supp_names", ArrayList(supplements.map { it.supplement.name }))
            dataMap.putStringArrayList("supp_doses", ArrayList(supplements.map { it.supplement.dose }))
            dataMap.putStringArrayList("supp_times", ArrayList(supplements.map { ReminderTimes.label(it.supplement.minutes) }))
            dataMap.putLongArray("supp_taken", supplements.map { it.takenAt ?: 0L }.toLongArray())
            dataMap.putStringArrayList("food_names", ArrayList(foods.map { it.name }))
            dataMap.putStringArrayList("food_meals", ArrayList(foods.map { it.meal.label }))
            dataMap.putStringArrayList("food_status", ArrayList(foods.map { it.status.name }))
            dataMap.putLongArray("food_kcal", foods.map { Math.round(it.kcal) }.toLongArray())
            dataMap.putStringArrayList("trend_days", ArrayList(week.map { it.format(DateTimeFormatter.ofPattern("EEE")) }))
            dataMap.putLongArray("trend_in", week.map { d -> Math.round(totals[d]?.kcalIn ?: 0.0) }.toLongArray())
            // Out is only meaningful with WHOOP or a base burn; 0 means unknown.
            dataMap.putLongArray("trend_out", week.map { d ->
                totals[d]?.let { t -> if (Analyzer.isComplete(t, settings.restingBurn)) Math.round(Analyzer.dayOut(t, settings.restingBurn)) else 0L } ?: 0L
            }.toLongArray())
            dataMap.putString("trend_summary", summary?.let {
                val word = if (it.avgNet <= 0) "deficit" else "surplus"
                "Avg ${"%,d".format(Math.abs(it.avgNet))} kcal/day $word · ${it.loggedDays} day${if (it.loggedDays == 1) "" else "s"}"
            } ?: "")
        }.asPutDataRequest().setUrgent()
        runCatching { Tasks.await(Wearable.getDataClient(app).putDataItem(req), 10, TimeUnit.SECONDS) }.onFailure { e ->
            // No Wear OS support on this phone: stop trying for this run of the app.
            if (e.cause is com.google.android.gms.common.api.ApiException &&
                (e.cause as com.google.android.gms.common.api.ApiException).statusCode == com.google.android.gms.common.api.CommonStatusCodes.API_NOT_CONNECTED
            ) unavailable = true
        }
    }
}

/**
 * Messages from the watch: supplement ticks ("<id>:1" taken, "<id>:0" not taken, for today) and food
 * descriptions to log. Food text goes into the same background queue as typed text on the phone,
 * where Gemini turns it into foods with calories; the watch sees the result on the next push.
 */
class WatchListenerService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WatchSync.LOG_FOOD_PATH) return logFood(String(event.data))
        if (event.path != WatchSync.TAKEN_PATH) return
        val (id, flag) = String(event.data).split(':').let { (it.getOrNull(0)?.toLongOrNull() ?: return) to (it.getOrNull(1) == "1") }
        val app = applicationContext as AarogyaApp
        val s = app.store.supplement(id) ?: return
        app.store.markSupplement(s, AppTime.today(), flag)
        if (flag) androidx.core.app.NotificationManagerCompat.from(this).cancel(com.example.aarogya.reminders.SupplementReminders.notificationId(id))
        WatchSync.push(this) // the app process may not be collecting changes right now
    }

    private fun logFood(text: String) {
        val description = text.trim().take(300).ifEmpty { return }
        val app = applicationContext as AarogyaApp
        app.store.addFoods(listOf(com.example.aarogya.data.FoodEntry(
            day = AppTime.today(), time = System.currentTimeMillis(), meal = com.example.aarogya.Draft.defaultMeal(),
            name = description.replaceFirstChar { it.uppercase() }, grams = null, kcal = 0.0, photo = null,
            source = "text", status = com.example.aarogya.data.FoodStatus.PENDING,
        )))
        com.example.aarogya.classify.ClassifyWorker.enqueue(app)
        WatchSync.push(this)
    }
}
