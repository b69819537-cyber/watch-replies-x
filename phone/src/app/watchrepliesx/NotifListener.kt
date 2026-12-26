// Reads notifications of chat apps and hands them to LinkService, with the notification's direct-reply action.
package app.watchrepliesx

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifListener : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        instance = this
        try {
            Settings.init(applicationContext)
            if (sbn.packageName == packageName) return
            val app = appShortName(sbn.packageName) ?: return
            val n = sbn.notification
            if (sbn.isOngoing || (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
            val extras = n.extras ?: return
            val title = (extras.getCharSequence(Notification.EXTRA_TITLE) ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG))
                ?.toString()?.trim().orEmpty()
            val text = (extras.getCharSequence(Notification.EXTRA_TEXT) ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
                ?.toString()?.trim().orEmpty()
            if (text.isEmpty() || text == "…") return
            // Some apps repost the same notification when other messages arrive: skip exact repeats.
            val sig = title + "\u0000" + text
            if (sig == lastSig) return
            lastSig = sig
            val reply = replyActionOf(n)
            LinkService.submit(OutMsg(sbn.packageName, app, title.ifEmpty { L.t(Settings.lang, "unknown_sender") }, text, reply, sbn.key))
        } catch (_: Throwable) {
            // a malformed notification must never crash the listener
        }
    }

    companion object {
        @Volatile private var lastSig = ""
        /** The bound listener, so the reply code can read the notifications on the phone as they are now. */
        @Volatile var instance: NotifListener? = null

        /** The direct-reply action of a notification: the free-form one first, else any action with a remote input. */
        fun replyActionOf(n: Notification): Notification.Action? {
            val acts = n.actions ?: return null
            return acts.firstOrNull { it.actionIntent != null && it.remoteInputs?.any { r -> r.allowFreeFormInput } == true }
                ?: acts.firstOrNull { it.actionIntent != null && it.remoteInputs?.isNotEmpty() == true }
        }

        /**
         * The reply action of the notification as it is on the phone now. An app rebuilds its notification (and the reply
         * PendingIntent inside it) when the chat gets more messages or the notification is updated; the action kept from
         * the moment it was posted can be stale, so the live one is read first. Falls back to the newest live
         * notification of the same app when the key is unknown.
         */
        fun freshReplyAction(key: String?, pkg: String): Notification.Action? {
            val s = instance ?: return null
            val list = runCatching { s.activeNotifications }.getOrNull() ?: return null
            val sbn = (if (!key.isNullOrEmpty()) list.firstOrNull { it.key == key } else null)
                ?: list.filter { it.packageName == pkg && !it.isOngoing && (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
                    .maxByOrNull { it.postTime }
                ?: return null
            return replyActionOf(sbn.notification)
        }

        /** Short app name the watch shows (telegram/whatsapp/sms/instagram/messenger/discord/x), null for other apps. */
        fun appShortName(pkg: String): String? = when (pkg) {
            "com.whatsapp", "com.whatsapp.w4b" -> "whatsapp"
            "org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus", "org.thunderdog.challegram" -> "telegram"
            "com.instagram.android" -> "instagram"
            "com.facebook.orca" -> "messenger"
            "com.discord" -> "discord"
            "com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging", "com.android.messaging" -> "sms"
            "com.twitter.android" -> "x"
            else -> null
        }
    }
}
