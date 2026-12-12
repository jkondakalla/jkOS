package net.jkos.tonearm.wear

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Notification
import net.jkos.tonearm.lessons.Nudges
import java.time.Instant
import java.time.ZoneId

/**
 * The "time for a lesson" tap. [Nudges.next] picks the time; an inexact alarm with a 10-minute
 * window rings it (no exact-alarm permission needed, and it lets the watch batch wake-ups).
 * When it rings, the work is counted again: if there is nothing to do, no notification.
 */
object Nudger {
    private const val CHANNEL = "lessons"
    private const val NOTIFICATION_ID = 7001
    private const val WINDOW_MS = 10 * 60_000L

    fun reschedule(context: Context, now: Long = System.currentTimeMillis()) {
        val store = Store.of(context)
        val settings = store.settings()
        val log = store.nudgeLog()
        val zone = runCatching { ZoneId.of(settings.timeZone) }.getOrDefault(ZoneId.systemDefault())
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        val sentToday = if (log.optString("day") == today) log.optInt("sent") else 0
        val last = log.optLong("last").takeIf { it > 0 }
        val at = Nudges.next(now, settings.nudges, sentToday, last, store.work(now))
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = alarmIntent(context)
        am.cancel(pi)
        if (at != null) am.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi)
    }

    internal fun ring(context: Context, now: Long = System.currentTimeMillis()) {
        val store = Store.of(context)
        val work = store.work(now)
        if (work > 0) {
            notify(context, work)
            val zone = runCatching { ZoneId.of(store.settings().timeZone) }.getOrDefault(ZoneId.systemDefault())
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
            val log = store.nudgeLog()
            val sent = if (log.optString("day") == today) log.optInt("sent") else 0
            store.putNudgeLog(log.put("day", today).put("sent", sent + 1).put("last", now))
        }
        reschedule(context, now)
    }

    private fun notify(context: Context, work: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.nudge_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, LessonActivity::class.java).putExtra(LessonActivity.EXTRA_START, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (work == 1) "1 card is ready" else "$work cards are ready"
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("Time for a lesson")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .build()
        nm.notify(NOTIFICATION_ID, n)
    }

    internal fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, NudgeReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class NudgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        Thread { try { Nudger.ring(context) } finally { done.finish() } }.start()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Nudger.reschedule(context)
    }
}
