package app.sandesh.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import app.sandesh.MainActivity
import app.sandesh.core.Category
import app.sandesh.core.OtpExtractor
import app.sandesh.core.Sender
import app.sandesh.core.SenderParser
import app.sandesh.data.Contacts
import app.sandesh.data.splitRecipients
import app.sandesh.otp.CopyOtpReceiver
import app.sandesh.sms.NotificationActionReceiver

/**
 * New-message notifications. Each tab gets its own Android notification channel at HIGH
 * importance while defaulting Promotions/Deals to silent via `.setSilent(...)`, so switching
 * any tab to "Alert" in Settings actually pops up with sound.
 */
object Notifications {
    const val KEY_REPLY = "reply"
    const val TAG_MESSAGE = "msg"
    /** A code has its own notification, so the bank's next text can't replace it and its Copy button. */
    const val TAG_OTP = "otp"
    const val TAG_MMS_ERROR = "mms_err"
    /** Notification.FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY, set by Android 15+ but missing from the public SDK. */
    private const val FLAG_KEPT_AFTER_REPLY = 0x00010000

    private val channels = mapOf(
        Category.PERSONAL to Triple("personal", "Personal messages", NotificationManager.IMPORTANCE_HIGH),
        Category.OTP to Triple("otp", "One-time passwords", NotificationManager.IMPORTANCE_HIGH),
        Category.TRANSACTIONS to Triple("transactions", Category.TRANSACTIONS.label, NotificationManager.IMPORTANCE_HIGH),
        // Use a fresh channel id so existing installs that locked "promotions" at IMPORTANCE_LOW
        // can actually alert when the user selects "Alert" mode.
        Category.PROMOTIONS to Triple("deals_alerts", Category.PROMOTIONS.label, NotificationManager.IMPORTANCE_HIGH),
    )

    fun idFor(threadId: Long) = threadId.toInt()

    fun channelId(c: Category): String = channels.getValue(c).first

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        channels.values.forEach { (id, name, importance) ->
            nm.createNotificationChannel(NotificationChannel(id, name, importance))
        }
    }

    /** Cancels a thread's notification cleanly (its code, its latest text and the legacy untagged one). */
    @Synchronized // so a text being added to the notification can't bring back what was just cleared
    fun cancelThread(context: Context, threadId: Long) {
        val nm = NotificationManagerCompat.from(context)
        val id = idFor(threadId)
        nm.cancel(TAG_MESSAGE, id)
        nm.cancel(TAG_OTP, id)
        nm.cancel(id)
    }

    /**
     * [chatAddress] is the whole conversation (every member of a group), which is what
     * "Move to category" saved; it's just the sender for one-to-one chats.
     */
    fun showIncoming(
        context: Context,
        address: String,
        body: String,
        threadId: Long,
        group: Boolean = false,
        chatAddress: String = address,
        subId: Int? = null,
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        createChannels(context)

        // A blocked business's adverts are silent even while its chat stays in the inbox for an alert.
        if (!group && app.sandesh.data.SpamFilter.get(context).silences(chatAddress, body)) return
        // Likely scams go to the Spam folder without a sound or a notification.
        if (!group && app.sandesh.data.SpamFilter.get(context).verdict(chatAddress, body) {
                app.sandesh.data.MessageStore(context).recentTexts(threadId)
            } != null
        ) return

        // The tab the user moved this sender to wins, so its channel (and sound) follows.
        val category = app.sandesh.data.SavedOverrides.get(context).classify(chatAddress, body)
        val prefs = app.sandesh.settings.Prefs.get(context)
        val mode = prefs.notifyMode(category)
        if (mode == app.sandesh.settings.NotifyMode.OFF) return
        val name = Contacts.displayName(context, address)
        val id = idFor(threadId)
        val otp = if (category == Category.OTP) OtpExtractor.extract(body) else null
        val showOtpInHeader = otp != null && prefs.otpCopyInNotification

        val open = PendingIntent.getActivity(
            context, id,
            Intent(MainActivity.ACTION_OPEN_THREAD, android.net.Uri.parse("sandesh://thread/$threadId"), context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_THREAD_ID, threadId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(context, channels.getValue(category).first)
            .setSmallIcon(app.sandesh.R.drawable.ic_stat_sandesh)
            .setContentTitle(if (showOtpInHeader) "OTP $otp · $name" else name)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(mode == app.sandesh.settings.NotifyMode.SILENT)

        // On the lock screen show only that a message came, not who or what. OTPs are always
        // hidden there: anyone holding a locked phone could otherwise read a bank code.
        if (prefs.hideOnLockScreen || otp != null) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            builder.setPublicVersion(
                NotificationCompat.Builder(context, channels.getValue(category).first)
                    .setSmallIcon(app.sandesh.R.drawable.ic_stat_sandesh)
                    .setContentTitle(if (otp != null) "OTP received" else "New message")
                    .setContentText(if (otp != null) "Unlock to see the code" else "Unlock to read")
                    .build()
            )
        }

        if (otp != null) {
            if (prefs.otpCopyInNotification) {
                builder.addAction(0, "Copy $otp", copyIntent(context, otp, id))
            }
            builder.setTimeoutAfter(10 * 60 * 1000L) // OTPs expire; tidy up after 10 minutes
        }
        // Quick reply only for one-to-one chats; group replies are sent from the app.
        if (category == Category.PERSONAL && !group) {
            val reply = RemoteInput.Builder(KEY_REPLY).setLabel("Reply").build()
            builder.addAction(
                NotificationCompat.Action.Builder(0, "Reply", actionIntent(context, NotificationActionReceiver.ACTION_REPLY, threadId, address, subId, mutable = true))
                    .addRemoteInput(reply)
                    .setAllowGeneratedReplies(true)
                    .build()
            )
        }
        builder.addAction(0, "Mark as read", actionIntent(context, NotificationActionReceiver.ACTION_MARK_READ, threadId, address, subId, mutable = false))

        // The chat was opened while this was being put together: it's being read, so no sound either.
        if (VisibleChat.isShowing(threadId)) return
        val nm = NotificationManagerCompat.from(context)
        // Looked up before the lock: contacts can be slow, and opening a chat waits for the lock.
        val groupTitle = if (group) splitRecipients(chatAddress).joinToString(", ") { Contacts.displayName(context, it) } else null
        when {
            otp != null -> nm.notify(TAG_OTP, id, builder.build())
            // Two texts can arrive on two threads at once; one at a time, so neither misses the other.
            group || category == Category.PERSONAL || SenderParser.parse(address) is Sender.Person -> synchronized(this) {
                builder.setStyle(chatStyle(context, address, name, body, id, groupTitle))
                nm.notify(TAG_MESSAGE, id, builder.build())
            }
            else -> nm.notify(TAG_MESSAGE, id, builder.build())
        }
        // Or it was opened just now, during the call above.
        if (VisibleChat.isShowing(threadId)) cancelThread(context, threadId)
    }

    /** This text under the ones the chat's notification already shows, so none is lost when several arrive. */
    private fun chatStyle(
        context: Context, address: String, name: String, body: String, id: Int, groupTitle: String?,
    ): NotificationCompat.MessagingStyle {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
        if (groupTitle != null) {
            style.isGroupConversation = true
            style.conversationTitle = groupTitle
        }
        // Read back from the notification itself: once it's swiped away or the chat is read,
        // the next text starts afresh. Android keeps the newest 25.
        shownMessages(context, id).forEach(style::addMessage)
        val sender = Person.Builder().setName(name.ifBlank { "Unknown" }).setKey(address).build()
        return style.addMessage(body, System.currentTimeMillis(), sender)
    }

    private fun shownMessages(context: Context, id: Int): List<NotificationCompat.MessagingStyle.Message> = runCatching {
        val shown = context.getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.tag == TAG_MESSAGE && it.id == id }?.notification
        when {
            shown == null -> emptyList()
            // Android 15 can keep a notification up for a while after a quick reply; its texts have been answered.
            shown.flags and FLAG_KEPT_AFTER_REPLY != 0 -> emptyList()
            else -> NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown)?.messages.orEmpty()
        }
    }.getOrDefault(emptyList())

    /** An MMS notification arrived but the download failed (often: mobile data is off). */
    fun showMmsFailed(context: Context, from: String?) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        createChannels(context)
        val name = from?.let { Contacts.displayName(context, it) } ?: "someone"
        val n = NotificationCompat.Builder(context, channels.getValue(Category.PERSONAL).first)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Couldn't download MMS from $name")
            .setContentText("Turn on mobile data. The sender can also resend it.")
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(TAG_MMS_ERROR, ("mms" + from).hashCode(), n)
    }

    private fun copyIntent(context: Context, code: String, notificationId: Int) = PendingIntent.getBroadcast(
        context, notificationId,
        Intent(context, CopyOtpReceiver::class.java)
            .putExtra(CopyOtpReceiver.EXTRA_CODE, code)
            .putExtra(CopyOtpReceiver.EXTRA_NOTIFICATION_ID, notificationId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun actionIntent(context: Context, action: String, threadId: Long, address: String, subId: Int?, mutable: Boolean): PendingIntent {
        // A reply's typed text is added to the intent by the system, so it must be mutable.
        val mutability = when {
            !mutable -> PendingIntent.FLAG_IMMUTABLE
            Build.VERSION.SDK_INT >= 31 -> PendingIntent.FLAG_MUTABLE
            else -> 0
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutability
        return PendingIntent.getBroadcast(
            context, (threadId * 10 + (if (mutable) 1 else 2)).toInt(),
            Intent(action, null, context, NotificationActionReceiver::class.java)
                .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)
                .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, address)
                .putExtra(NotificationActionReceiver.EXTRA_SUB_ID, subId ?: -1),
            flags,
        )
    }
}
