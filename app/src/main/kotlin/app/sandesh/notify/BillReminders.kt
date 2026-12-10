package app.sandesh.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.sandesh.MainActivity
import app.sandesh.core.Bill
import app.sandesh.core.Bills
import app.sandesh.data.MessageStore
import app.sandesh.settings.Prefs
import app.sandesh.ui.inr
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reminds before a credit card bill's pay-by date, all on the phone: once a day (around 9:30 in
 * the morning) Sandesh reads the card statement SMS it already has and posts a notification for
 * any unpaid bill that is due within the chosen number of days, then again on the day itself.
 * Uses an inexact alarm, so no exact-alarm permission and nothing leaves the phone.
 */
object BillReminders {
    const val CHANNEL = "bills"
    private const val TAG = "SandeshBills"
    private const val ACTION_CHECK = "app.sandesh.action.CHECK_BILLS"
    private val checkAt: LocalTime = LocalTime.of(9, 30)
    /** Statements older than this can't still be due. */
    private const val LOOK_BACK_DAYS = 60L

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Bill reminders", NotificationManager.IMPORTANCE_HIGH))
    }

    /** Sets (or moves) tomorrow's or today's daily check. Safe to call often. */
    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = checkIntent(context)
        if (days(context) <= 0) { am.cancel(pi); return }
        val now = LocalDateTime.now()
        val next = now.toLocalDate().atTime(checkAt).let { if (it.isAfter(now)) it else it.plusDays(1) }
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Re-arms the daily check and runs it now, off the main thread (after a settings change). */
    fun refresh(context: Context) {
        val app = context.applicationContext
        Thread { schedule(app); check(app) }.start()
    }

    /**
     * Posts today's reminders that haven't been posted yet. Before the morning check time it does
     * nothing, so opening the app at night doesn't wake anyone with a bill.
     */
    @Synchronized
    fun check(context: Context, now: LocalDateTime = LocalDateTime.now()) {
        val days = days(context)
        if (days <= 0 || now.toLocalTime().isBefore(LocalTime.of(8, 0))) {
            android.util.Log.d(TAG, "check skipped: days=$days at ${now.toLocalTime()}")
            return
        }
        val today = now.toLocalDate()
        val since = today.minusDays(LOOK_BACK_DAYS).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val bills = runCatching {
            val store = MessageStore(context)
            app.sandesh.data.SandeshIndex.get(context).sync(store)
            store.bills(since)
        }.getOrElse { android.util.Log.w(TAG, "couldn't read bills", it); return }
        android.util.Log.d(TAG, "check: ${bills.size} bill(s), today=$today, days=$days")
        val sent = context.getSharedPreferences("bill_reminders", Context.MODE_PRIVATE)
        val done = sent.getStringSet("sent", emptySet()).orEmpty().toMutableSet()
        // Forget reminders for bills that are long past, so the list stays small.
        done.removeAll { key -> key.substringAfterLast('|').let { runCatching { LocalDate.parse(it).isBefore(today.minusDays(30)) }.getOrDefault(true) } }
        bills.forEach { bill ->
            val kind = Bills.reminderToday(bill, today, days) ?: return@forEach
            val key = "${bill.accountKey}|${kind.name}|${bill.dueDate}"
            if (key in done) return@forEach
            if (notify(context, bill, kind, today)) done += key
        }
        sent.edit().putStringSet("sent", done).commit()
    }

    /** 0 when reminders are off, or the feature isn't switched on yet. */
    private fun days(context: Context): Int = Prefs.get(context).let { if (it.isOn(app.sandesh.settings.Feature.BILL_REMINDERS)) it.billReminder.days else 0 }

    fun title(bill: Bill, today: LocalDate): String {
        val card = bill.name + (bill.last4?.let { " card ··$it" } ?: " card")
        return when (val left = bill.daysLeft(today)) {
            0L -> "$card bill is due today"
            1L -> "$card bill is due tomorrow"
            else -> "$card bill is due in $left days"
        }
    }

    /** [showAmount] false (balances are locked) leaves the amount out, as the Upcoming card does. */
    fun text(bill: Bill, showAmount: Boolean = true): String =
        "Pay ${if (showAmount) bill.amount.inr() + " " else "the bill "}by ${bill.dueDate.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH))} to avoid late fees."

    private fun notify(context: Context, bill: Bill, kind: Bills.Reminder, today: LocalDate): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        createChannel(context)
        val showAmount = !Prefs.get(context).balanceLock
        val id = ("bill" + bill.accountKey).hashCode()
        val open = PendingIntent.getActivity(
            context, id,
            // Its own action and data, so Android never treats it as the same intent as the
            // launcher's (it would then just bring the running app forward and drop the extra).
            Intent(MainActivity.ACTION_OPEN_UPCOMING, android.net.Uri.parse("sandesh://upcoming/${bill.accountKey.hashCode()}"), context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_UPCOMING)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(app.sandesh.R.drawable.ic_stat_sandesh)
            .setContentTitle(title(bill, today))
            .setContentText(text(bill, showAmount))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text(bill, showAmount)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            // The amount stays off the lock screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(app.sandesh.R.drawable.ic_stat_sandesh)
                    .setContentTitle(if (kind == Bills.Reminder.DUE_TODAY) "A card bill is due today" else "A card bill is due soon")
                    .build()
            )
            .build()
        NotificationManagerCompat.from(context).notify("bill", id, n)
        return true
    }

    private fun checkIntent(context: Context) = PendingIntent.getBroadcast(
        context, 7001,
        Intent(ACTION_CHECK, null, context, BillReminderReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** The daily check, and re-arming it after a restart or an app update (alarms don't survive those). */
class BillReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try {
                if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) {
                    BillReminders.check(context)
                }
                BillReminders.schedule(context)
            } catch (t: Throwable) {
                android.util.Log.w("SandeshBills", "bill reminder receiver failed", t)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
