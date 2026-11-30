package com.example.aarogya.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.aarogya.AarogyaApp
import com.example.aarogya.MainActivity
import com.example.aarogya.R
import com.example.aarogya.data.AppTime
import com.example.aarogya.data.Supplement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/**
 * One daily alarm per enabled supplement at its time (tracking time zone). The notification has
 * "Done" (logs today's dose) and "Snooze 5 min" actions. Alarms are exact so the reminder and the
 * snooze ring on time.
 */
object SupplementReminders {
    const val CHANNEL = "supplement_reminders"
    const val SNOOZE_MINUTES = 5
    private const val EXTRA_ID = "supplement_id"
    const val ACTION_FIRE = "com.example.aarogya.supplement.FIRE"
    const val ACTION_DONE = "com.example.aarogya.supplement.DONE"
    const val ACTION_SNOOZE = "com.example.aarogya.supplement.SNOOZE"

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Supplement reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders to take your supplements, with Done and Snooze"
            }
        )
    }

    fun scheduleAll(context: Context) {
        val app = context.applicationContext as AarogyaApp
        app.store.supplements().forEach { schedule(context, it) }
    }

    /** (Re)schedules [s]'s next daily reminder, or cancels it when the reminder is off. */
    fun schedule(context: Context, s: Supplement) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = broadcast(context, ACTION_FIRE, s.id, DAILY)
        am.cancel(pi)
        if (!s.enabled) return
        val at = ReminderTimes.next(ZonedDateTime.now(AppTime.zone), s.minutes)
        setAlarm(am, at.toInstant().toEpochMilli(), pi)
    }

    /** Exact when the app may set exact alarms (it declares USE_EXACT_ALARM), otherwise Android's inexact best effort. */
    private fun setAlarm(am: AlarmManager, at: Long, pi: PendingIntent) {
        if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Removes everything for a deleted supplement: both alarms and any showing notification. */
    fun cancel(context: Context, id: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        am.cancel(broadcast(context, ACTION_FIRE, id, DAILY))
        am.cancel(broadcast(context, ACTION_FIRE, id, SNOOZE))
        NotificationManagerCompat.from(context).cancel(notificationId(id))
    }

    internal fun snooze(context: Context, id: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val at = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L
        setAlarm(am, at, broadcast(context, ACTION_FIRE, id, SNOOZE))
    }

    internal fun notify(context: Context, s: Supplement) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            context, (3_000_000 + s.id).toInt(),
            Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Time for ${s.name}")
            .setContentText(if (s.dose.isNotBlank()) "${s.dose} · tap Done once you've taken it." else "Tap Done once you've taken it.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, "Done", broadcast(context, ACTION_DONE, s.id, DAILY))
            .addAction(0, "Snooze $SNOOZE_MINUTES min", broadcast(context, ACTION_SNOOZE, s.id, DAILY))
            .build()
        NotificationManagerCompat.from(context).notify(notificationId(s.id), n)
    }

    fun notificationId(id: Long) = (1_000_000 + id).toInt()

    // Request codes keep the daily alarm, the snooze alarm and each action separate per supplement.
    private const val DAILY = 0
    private const val SNOOZE = 1
    private fun broadcast(context: Context, action: String, id: Long, kind: Int): PendingIntent {
        val base = when (action) { ACTION_FIRE -> 0; ACTION_DONE -> 2; else -> 3 } + kind
        return PendingIntent.getBroadcast(
            context, (2_000_000 + id * 4 + base).toInt(),
            Intent(context, SupplementReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    internal fun id(intent: Intent) = intent.getLongExtra(EXTRA_ID, -1)
}

/** Reminder alarms and the notification's Done / Snooze buttons. */
class SupplementReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = SupplementReminders.id(intent).takeIf { it > 0 } ?: return
        val app = context.applicationContext as AarogyaApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val s = app.store.supplement(id) ?: return@launch SupplementReminders.cancel(context, id)
                val today = AppTime.today()
                when (intent.action) {
                    SupplementReminders.ACTION_FIRE -> {
                        val taken = app.store.supplementDoses(today, today).any { it.supplementId == id }
                        if (!taken && s.enabled) SupplementReminders.notify(context, s)
                        SupplementReminders.schedule(context, s) // the next daily one (a snooze never moves it)
                    }
                    SupplementReminders.ACTION_DONE -> {
                        app.store.markSupplement(s, today, taken = true)
                        NotificationManagerCompat.from(context).cancel(SupplementReminders.notificationId(id))
                    }
                    SupplementReminders.ACTION_SNOOZE -> {
                        NotificationManagerCompat.from(context).cancel(SupplementReminders.notificationId(id))
                        SupplementReminders.snooze(context, id)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
