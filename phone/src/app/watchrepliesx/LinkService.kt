// Foreground service: keeps the BLE link to the watch, sends notifications to the Watch Replies X app and carries
// replies back. Protocol: ANDROID_COMPANION.md; BLE wire: cmf-watch-sdk docs/abi-1.1.md.
package app.watchrepliesx

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.os.IBinder
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class OutMsg(
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val action: Notification.Action?,
    val key: String = "",
)

/** Where a message shown on the watch came from: its app, the notification key, and the reply action seen when it was posted. */
class Target(val pkg: String, val action: Notification.Action?, val title: String, val key: String)

class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val wire = LinkedBlockingQueue<ByteArray>()
    /** Phone-rendered message bitmaps by message id, so the watch can ask again when a history message opens. */
    private val imgCache = object : LinkedHashMap<Int, List<ByteArray>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<ByteArray>>?) = size > 16
    }
    @Volatile private var lastFrames: List<ByteArray> = emptyList()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Settings.init(this)
        appCtx = applicationContext
        val lang = Settings.lang
        ensureChannel("service", L.t(lang, "channel_service"), NotificationManager.IMPORTANCE_LOW)
        ensureChannel("notice", L.t(lang, "channel_notice"), NotificationManager.IMPORTANCE_HIGH)
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "service")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Watch Replies X")
            .setContentText(statusText(lang))
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            status = "svc"
            statusArg = e.message ?: ""
            if (installPhase == INST_WAITING || installPhase == INST_RUNNING) {
                installPhase = INST_ERROR
                installDetail = "service"
            }
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (job == null) job = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        if (installPhase == INST_WAITING || installPhase == INST_RUNNING) {
            installPhase = INST_ERROR
            installDetail = "service"
        }
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun run() {
        while (scope.isActive) {
            val link = BleLink(this)
            try {
                status = "connecting"
                statusArg = ""
                link.connect()
                status = "key"
                val s = KSession.open(link, pollMs = 250)
                status = "conn"
                log(L.t(Settings.lang, "log_connected"))
                settingsDirty.set(true)
                listen(s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(L.t(Settings.lang, "log_conn_err", e.message ?: ""))
                status = "disconnect"
                statusArg = e.message ?: ""
            } finally {
                runCatching { link.disconnect() }
            }
            delay(5_000)
        }
    }

    private suspend fun sendFrame(s: KSession, f: ByteArray): Boolean = try {
        s.send(f)
        true
    } catch (e: WireError.NoApp) {
        log(L.t(Settings.lang, "log_no_app"))
        false
    }

    private suspend fun listen(s: KSession) {
        val replies = HashMap<Int, StringBuilder>()
        while (scope.isActive) {
            // ---- watch app update: a package queued by the phone screen is uploaded now ----
            val pending = installQueue.getAndSet(null)
            if (pending != null) {
                runInstall(s, pending)
                continue
            }
            // ---- quick replies / watch language changed on the phone ----
            if (settingsDirty.getAndSet(false)) {
                for (f in settingsFrames()) sendFrame(s, f)
            }
            // ---- watch <- phone: answers to the watch and new notifications ----
            while (true) {
                val f = wire.poll() ?: break
                sendFrame(s, f)
            }
            while (true) {
                val m = outbox.poll() ?: break
                val id = nextMessageId()
                val frames = ArrayList<ByteArray>()
                // Sender names in a script the watch lacks go out as Latin letters; the message text itself keeps
                // its original language and follows as a phone-rendered bitmap when the watch fonts cannot draw it.
                frames += buildMessageFrames(id, m.app, watchName(m.title), m.text)
                val img = msgImageFrames(id, m.text)
                if (img.isNotEmpty()) {
                    frames += img
                    imgCache[id] = img
                }
                putTarget(id, Target(m.pkg, m.action, m.title, m.key))
                lastFrames = frames
                var sent = true
                for (f in frames) {
                    if (!sendFrame(s, f)) {
                        sent = false
                        break
                    }
                }
                if (sent) log(L.t(Settings.lang, "log_msg", m.title))
            }
            // ---- watch -> phone ----
            val data = try {
                s.recvFrom(250, 250).second
            } catch (_: WireError.Timeout) {
                continue
            }
            val text = String(data, Charsets.UTF_8)
            when {
                text == "PING" -> wire.offer("PONG".toByteArray())
                text == "CMD:SYNC" -> {
                    settingsDirty.set(true)
                    lastFrames.forEach { wire.offer(it) }
                }
                text.startsWith("CMD:BITMAP:") -> {
                    // The watch opened an older history message: send its phone-rendered bitmap again.
                    val id = text.substring(11).toIntOrNull()
                    val frames = if (id != null) imgCache[id] else null
                    if (frames != null) frames.forEach { wire.offer(it) } else log(L.t(Settings.lang, "log_bmp_missing", id ?: "?"))
                }
                text.startsWith("CMD:LBL:") -> {
                    // The watch needs a UI label of a phone-rendered language: draw it with Android's fonts and send it.
                    val id = text.substring(8).toIntOrNull()
                    val lang = Settings.lang
                    if (id != null && lang in 2 until L.COUNT && id in 0 until LB_COUNT) {
                        labelImageFrames(lang, id).forEach { wire.offer(it) }
                    }
                }
                text.startsWith("CMD:REPLY:") -> {
                    // CMD:REPLY:<id>:<idx>:<total>:<chunk>
                    val p = text.split(":", limit = 5)
                    if (p.size == 5) {
                        val id = p[2].toIntOrNull() ?: -1
                        val idx = p[3].toIntOrNull() ?: -1
                        val rest = p[4].split(":", limit = 2)
                        val total = rest.getOrNull(0)?.toIntOrNull() ?: -1
                        val chunk = rest.getOrNull(1) ?: ""
                        if (id >= 0 && total >= 1) {
                            val sb = replies.getOrPut(id) { StringBuilder() }
                            sb.append(chunk)
                            if (idx == total - 1) {
                                replies.remove(id)
                                deliverReply(id, sb.toString())
                            }
                        }
                    }
                }
            }
        }
    }

    /** Uploads a watch app package over the open session and records the outcome for the phone screen. */
    private suspend fun runInstall(s: KSession, pkg: ByteArray) {
        installPhase = INST_RUNNING
        installProgress = 0.0
        installDetail = ""
        try {
            val lang = Settings.lang
            when (val out = WatchInstall.installOrUpdate(s, pkg, { p -> installProgress = p }, lang, { m -> log(m) })) {
                is InstallOutcome.Installed -> {
                    installDetail = out.version.toString()
                    installPhase = INST_DONE
                    log(L.t(lang, "log_installed", out.version, out.slot))
                }
                is InstallOutcome.UpToDate -> {
                    installDetail = out.version.toString()
                    installPhase = INST_UP_TO_DATE
                    log(L.t(lang, "log_uptodate", out.version))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: InstallFailure.Busy) {
            installDetail = "busy"
            installPhase = INST_ERROR
            log(L.t(Settings.lang, "log_fail_busy"))
        } catch (e: InstallFailure.NoSlot) {
            installDetail = "noslot"
            installPhase = INST_ERROR
            log(L.t(Settings.lang, "log_fail_noslot"))
        } catch (e: InstallFailure.Stub) {
            installDetail = "stub"
            installPhase = INST_ERROR
            log(L.t(Settings.lang, "log_fail_stub"))
        } catch (e: InstallFailure.Message) {
            installDetail = e.message ?: "error"
            installPhase = INST_ERROR
            log(L.t(Settings.lang, "log_fail_msg", e.message ?: ""))
        } catch (e: InstallFailure.Refused) {
            installDetail = "refused %02X".format(e.status)
            installPhase = INST_ERROR
            log(L.t(Settings.lang, "log_fail_refused", "%02X".format(e.status)))
        } catch (e: Exception) {
            installDetail = "error"
            installPhase = INST_ERROR
            log(L.t(Settings.lang, "log_fail_err", e.message ?: ""))
        }
    }

    /**
     * Sends the reply text through the notification's direct-reply action. The action is read from the live
     * notification first (an app rebuilds its notification and the reply PendingIntent inside it when the chat gets
     * more messages, so the action kept from posting time can be stale); the kept action is the second try. The
     * clipboard is used only when no reply action can take the text.
     */
    private fun deliverReply(id: Int, full: String) {
        val t = getTarget(id)
        var ok = false
        var why = ""
        if (t == null) {
            why = "no message $id"
        } else {
            val tries = ArrayList<Notification.Action>()
            NotifListener.freshReplyAction(t.key, t.pkg)?.let { tries += it }
            t.action?.let { a -> if (tries.none { it === a }) tries += a }
            if (tries.isEmpty()) why = "no reply action"
            for (act in tries) {
                val inputs = act.remoteInputs?.filterNotNull()?.filter { it.allowFreeFormInput }.orEmpty().ifEmpty {
                    act.remoteInputs?.filterNotNull().orEmpty()
                }
                if (inputs.isEmpty()) {
                    why = "no remote input"
                    continue
                }
                try {
                    val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    val b = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, full) } }
                    RemoteInput.addResultsToIntent(inputs.toTypedArray(), fill, b)
                    if (android.os.Build.VERSION.SDK_INT >= 28) RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
                    act.actionIntent.send(this, 0, fill, null, null, null, replyOptions())
                    ok = true
                    break
                } catch (e: Exception) {
                    why = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
                }
            }
        }
        if (!ok) {
            val cm = getSystemService(ClipboardManager::class.java)
            runCatching { cm?.setPrimaryClip(ClipData.newPlainText(L.t(Settings.lang, "clip_label"), full)) }
            notifyText(L.t(Settings.lang, "notif_reply_copied"), full)
            if (why.isNotEmpty()) log(L.t(Settings.lang, "log_reply_fail", why))
        }
        wire.offer("SENT|$id|${if (ok) 1 else 0}".toByteArray())
        log(L.t(Settings.lang, if (ok) "log_reply_sent" else "log_reply_clip"))
    }

    /** ActivityOptions that let a reply action start its app from the background (Android 14+). */
    private fun replyOptions(): Bundle? {
        if (android.os.Build.VERSION.SDK_INT < 34) return null
        val o = ActivityOptions.makeBasic()
        o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        return o.toBundle()
    }

    private fun notifyText(title: String, text: String) {
        val pi = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "notice")
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java)?.notify(3, n)
    }

    private fun ensureChannel(id: String, name: String, importance: Int) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(id) == null) nm.createNotificationChannel(NotificationChannel(id, name, importance))
    }

    companion object {
        @Volatile var running = false
        /** Status code: "off", "connecting", "key", "conn", "disconnect" or "svc" (see statusText). */
        @Volatile var status = "off"
        /** Detail of the status (the error message for "disconnect" and "svc"). */
        @Volatile var statusArg = ""

        /** The service status in language `lang`. */
        fun statusText(lang: Int): String = when (status) {
            "conn" -> L.t(lang, "status_conn")
            "connecting" -> L.t(lang, "status_connecting")
            "key" -> L.t(lang, "status_key")
            "disconnect" -> L.t(lang, "status_disconnect", statusArg)
            "svc" -> L.t(lang, "log_svc_fail", statusArg)
            else -> L.t(lang, "status_off")
        }

        // ---- watch app update (install / update from the phone) ----
        const val INST_IDLE = 0
        const val INST_WAITING = 1
        const val INST_RUNNING = 2
        const val INST_DONE = 3
        const val INST_UP_TO_DATE = 4
        const val INST_ERROR = 5
        @Volatile var installPhase = INST_IDLE
        @Volatile var installProgress = 0.0
        @Volatile var installDetail = ""
        private val installQueue = java.util.concurrent.atomic.AtomicReference<ByteArray?>()
        private val settingsDirty = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Queues a watch package for writing to the watch; the service uploads it as soon as the link is open. */
        fun requestInstall(pkg: ByteArray) {
            installDetail = ""
            installProgress = 0.0
            installPhase = INST_WAITING
            installQueue.set(pkg)
        }

        /** The language, theme, vibration or quick replies changed: send them again on the next link turn. */
        fun pushSettings() {
            settingsDirty.set(true)
        }

        fun clearInstall() {
            installPhase = INST_IDLE
            installDetail = ""
            installProgress = 0.0
        }

        /** Drops a queued upload that never started (the watch link did not come up in time). */
        fun cancelWaitingInstall() {
            if (installPhase == INST_WAITING) {
                installQueue.set(null)
                installPhase = INST_IDLE
                installDetail = ""
                installProgress = 0.0
            }
        }

        /** Recent message targets by message id; kept across reconnects so a reply to an older watch message still finds its notification. */
        private val targets = object : LinkedHashMap<Int, Target>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Target>?) = size > 32
        }
        @Volatile private var appCtx: Context? = null

        @Synchronized
        fun putTarget(id: Int, t: Target) {
            targets[id] = t
        }

        @Synchronized
        fun getTarget(id: Int): Target? = targets[id]

        /** Next message id, saved on the phone so a restart of the service does not reuse an id for a different message. */
        @Synchronized
        private fun nextMessageId(): Int {
            val p = appCtx?.getSharedPreferences("watchrepliesx", Context.MODE_PRIVATE)
            val cur = p?.getInt("next_id", 1) ?: 1
            val next = if (cur >= 255) 1 else cur + 1
            p?.edit()?.putInt("next_id", next)?.apply()
            return cur
        }

        private val outbox = LinkedBlockingQueue<OutMsg>()
        private val logs = ArrayDeque<String>()
        private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

        fun submit(m: OutMsg) {
            if (outbox.size < 16) outbox.offer(m)
        }

        fun log(s: String) {
            synchronized(logs) {
                logs.addLast(fmt.format(Date()) + "  " + s)
                while (logs.size > 80) logs.removeFirst()
            }
        }

        fun logs(): List<String> = synchronized(logs) { logs.toList() }

        /** Clears the log (called when the language changes, so no line of the old language remains). */
        fun resetLogs() = synchronized(logs) { logs.clear() }
    }
}

