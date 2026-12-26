// The phone app screen: connection, notification access, watch app update, language, quick replies, watch theme and log.
// The chosen language drives every text of the phone app and of the watch (L.kt, generated from tools/langs_data.mjs).
// No AndroidX: plain android.* views with rounded cards in the watch's palette.
package app.watchrepliesx

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.content.Context

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val ui by lazy { Ui() }

    private var statusView: TextView? = null
    private var statusDot: View? = null
    private var statusSub: TextView? = null
    private var connBtn: TextView? = null
    private var notifBtn: TextView? = null
    private var installBtn: TextView? = null
    private var installBar: ProgressBar? = null
    private var installInfo: TextView? = null
    private val quickRows = ArrayList<TextView>()
    private var logView: TextView? = null
    private var afterPerms: (() -> Unit)? = null

    private inner class Ui {
        val lang = Settings.lang

        /** The text of `key` in the chosen language; {0}, {1}, ... are filled from `args`. */
        fun s(key: String, vararg args: Any?) = L.t(lang, key, *args)
    }

    private fun s(key: String, vararg args: Any?) = ui.s(key, *args)
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private val colorBg = Color.rgb(14, 14, 18)
    private val colorCard = Color.rgb(27, 27, 33)
    private val colorCard2 = Color.rgb(40, 40, 48)
    private val colorLine = Color.rgb(52, 52, 62)
    private val colorText = Color.rgb(244, 244, 248)
    private val colorDim = Color.rgb(160, 160, 172)
    /** The six watch themes: Midnight, Ocean, Emerald, Violet, Sunset, Mono. */
    private val themeColors = intArrayOf(
        Color.rgb(255, 106, 0),
        Color.rgb(40, 170, 255),
        Color.rgb(40, 220, 130),
        Color.rgb(170, 120, 255),
        Color.rgb(255, 90, 110),
        Color.rgb(240, 240, 245),
    )
    /** Accent colour of the phone screen: it follows the theme chosen for the watch. */
    private val colorOrange: Int get() = themeColors[Settings.theme.coerceIn(0, 5)]
    private val colorGreen = Color.rgb(48, 209, 88)
    private val colorRed = Color.rgb(255, 69, 58)

    private fun rounded(bg: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(bg)
            if (stroke != null) setStroke(dp(1f), stroke)
        }

    private fun label(text: String, size: Float, color: Int = colorText, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    /** A rounded button made of a TextView, so it looks the same on every Android skin. */
    private fun pill(text: String, primary: Boolean, onClick: () -> Unit): TextView =
        label(text, 15.5f, if (primary) Color.BLACK else colorText, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18f), dp(13f), dp(18f), dp(13f))
            background = rounded(if (primary) colorOrange else colorCard2, 18f, if (primary) null else colorLine)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun card(top: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
            background = rounded(colorCard, 22f, colorLine)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top.toFloat()) }
        }

    private fun full(top: Int) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top.toFloat()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.init(this)
        val pad = dp(16f)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(26f), pad, dp(30f))
            setBackgroundColor(colorBg)
            layoutDirection = if (L.rtl[ui.lang]) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        // ---- header ----
        root.addView(label("Watch Replies X", 27f, colorOrange, true))
        root.addView(label(s("sub"), 13.5f, colorDim), full(6))

        // ---- status / connection ----
        val c1 = card(18)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colorDim) }
        }
        row.addView(statusDot, LinearLayout.LayoutParams(dp(10f), dp(10f)).apply { marginEnd = dp(8f) })
        statusView = label("", 17f, colorText, true)
        row.addView(statusView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        c1.addView(row)
        statusSub = label("", 13.5f, colorDim)
        c1.addView(statusSub, full(4))
        connBtn = pill("", true) { onConnectClick() }
        c1.addView(connBtn, full(14))
        notifBtn = pill("", false) { onNotifClick() }
        c1.addView(notifBtn, full(8))
        root.addView(c1)

        // ---- one-button update: watch app and phone app ----
        val c2 = card(14)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row2.addView(label(s("upd_title"), 17f, colorText, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val wver = WatchPkg.bundledVersion(this)
        val aver = PhoneUpdate.appVersion(this)
        row2.addView(label(s("upd_ver", aver, wver), 13.5f, colorOrange, true))
        c2.addView(row2)
        c2.addView(label(s("upd_desc"), 13.5f, colorDim), full(6))
        installBtn = pill(s("upd_btn"), true) { startUpdate() }
        c2.addView(installBtn, full(14))
        installBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(colorOrange)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(colorCard2)
            visibility = View.GONE
        }
        c2.addView(installBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(8f)).apply { topMargin = dp(12f) })
        installInfo = label("", 13.5f, colorDim).apply { setLineSpacing(0f, 1.25f) }
        c2.addView(installInfo, full(8))
        root.addView(c2)

        // ---- language: one choice for the phone app and the watch ----
        val cL = card(14)
        cL.addView(label(s("lang_title"), 17f, colorText, true))
        cL.addView(label(s("lang_desc"), 13.5f, colorDim), full(6))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (r in 0 until (L.COUNT + 1) / 2) {
            val rowL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0..1) {
                val idx = r * 2 + c
                if (idx >= L.COUNT) {
                    rowL.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    continue
                }
                val on = idx == ui.lang
                val b = pill(L.native[idx], on) { if (Settings.lang != idx) setLanguage(idx) }
                rowL.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (c == 0) marginEnd = dp(6f) })
            }
            grid.addView(rowL, full(if (r == 0) 10 else 6))
        }
        cL.addView(grid)
        root.addView(cL)

        // ---- watch theme, vibration and a test message ----
        val cT = card(14)
        cT.addView(label(s("theme_title"), 17f, colorText, true))
        cT.addView(label(s("theme_desc"), 13.5f, colorDim), full(6))
        val sw = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val nameView = label("", 13.5f, colorOrange, true)
        for (i in 0..5) {
            val sel = Settings.theme == i
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(themeColors[i])
                    if (sel) setStroke(dp(3f), colorText) else setStroke(dp(2f), colorLine)
                }
                isClickable = true
                isFocusable = true
                contentDescription = s("theme_$i")
                setOnClickListener {
                    if (Settings.theme != i) {
                        Settings.theme = i
                        LinkService.pushSettings()
                        recreate()
                    }
                }
            }
            sw.addView(dot, LinearLayout.LayoutParams(dp(42f), dp(42f)).apply { marginEnd = dp(10f) })
            if (sel) nameView.text = s("theme_$i")
        }
        cT.addView(sw, full(12))
        cT.addView(nameView, full(6))
        val vrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        vrow.addView(label(s("vib_label"), 14.5f, colorText), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val vibSwitch = Switch(this).apply {
            isChecked = Settings.vib
            setOnCheckedChangeListener { _, on ->
                Settings.vib = on
                LinkService.pushSettings()
            }
        }
        vrow.addView(vibSwitch)
        cT.addView(vrow, full(12))
        cT.addView(pill(s("test_btn"), false) { sendTest() }, full(10))
        root.addView(cT)

        // ---- quick replies of the chosen language ----
        val c3 = card(14)
        c3.addView(label(s("quick_title"), 17f, colorText, true))
        c3.addView(label(s("quick_desc"), 13.5f, colorDim), full(6))
        for (i in 0..5) {
            val rowQ = label("", 15f, colorText).apply {
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                background = rounded(colorCard2, 14f)
                isClickable = true
                isFocusable = true
                setOnClickListener { openQuickDialog() }
            }
            quickRows += rowQ
            c3.addView(rowQ, full(6))
        }
        c3.addView(pill(s("quick_reset"), false) {
            Settings.resetQuick(Settings.lang)
            LinkService.pushSettings()
            refreshQuick()
        }, full(12))
        root.addView(c3)

        // ---- how to use ----
        val c4 = card(14)
        c4.addView(label(s("how_title"), 17f, colorText, true))
        c4.addView(label(s("how_text"), 13.5f, colorDim), full(8))
        root.addView(c4)

        // ---- log ----
        val c5 = card(14)
        c5.addView(label(s("log_title"), 17f, colorText, true))
        logView = label("", 11.5f, colorDim).apply { typeface = Typeface.MONOSPACE; setLineSpacing(0f, 1.25f) }
        c5.addView(logView, full(6))
        root.addView(c5)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(colorBg)
            addView(root)
        })
        refreshQuick()
        // The "reply copied to clipboard" notice needs this; ask once as soon as the screen opens.
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            runCatching { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11) }
        }
    }

    /** One language for everything: phone UI, watch UI, quick replies and logs. */
    private fun setLanguage(i: Int) {
        Settings.lang = i
        LinkService.pushSettings()
        LinkService.resetLogs()
        recreate()
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 500)
        }
    }

    override fun onResume() {
        super.onResume()
        if (Upd.pendingPerm) {
            Upd.pendingPerm = false
            if (PhoneUpdate.canInstall(this)) startUpdate() else refresh()
        }
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ---- permissions ----

    private fun missingPerms(): List<String> {
        val out = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) out += Manifest.permission.BLUETOOTH_CONNECT
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) out += Manifest.permission.BLUETOOTH_SCAN
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) out += Manifest.permission.POST_NOTIFICATIONS
        return out
    }

    private fun runWithPerms(then: () -> Unit) {
        val need = missingPerms()
        if (need.isEmpty()) {
            then()
            return
        }
        afterPerms = then
        requestPermissions(need.toTypedArray(), 10)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            val cb = afterPerms
            afterPerms = null
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) cb?.invoke()
        }
    }

    // ---- actions ----

    private fun notifGranted(): Boolean {
        val nm = getSystemService(NotificationManager::class.java) ?: return false
        return nm.isNotificationListenerAccessGranted(ComponentName(this, NotifListener::class.java))
    }

    /**
     * Shows the privacy warning (the same text as the store page and the README), then opens the
     * notification-access settings. Nothing is read before the user has seen it and tapped Continue.
     */
    private fun onNotifClick() {
        if (notifGranted()) {
            openNotifSettings()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(s("privacy_title"))
            .setMessage(s("privacy_text"))
            .setNegativeButton(s("cancel"), null)
            .setPositiveButton(s("privacy_ok")) { _, _ -> openNotifSettings() }
            .show()
    }

    private fun openNotifSettings() {
        runCatching { startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }

    private fun startLink() {
        if (!notifGranted()) {
            onNotifClick()
            return
        }
        runCatching { startForegroundService(Intent(this, LinkService::class.java)) }
    }

    private fun onConnectClick() {
        if (LinkService.running) {
            stopService(Intent(this, LinkService::class.java))
            return
        }
        runWithPerms { startLink() }
    }

    /** The one update button: first the watch app (it needs the link), then the phone app. */
    private fun startUpdate() {
        if (Upd.running || PhoneUpdate.installing) return
        if (!PhoneUpdate.canInstall(this)) {
            Upd.phonePhase = Upd.PHONE_NEED_PERM
            Upd.pendingPerm = true
            refresh()
            runCatching {
                startActivity(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            }.onFailure { Upd.pendingPerm = false }
            return
        }
        startUpdateAll()
    }

    private fun startUpdateAll() {
        if (Upd.running) return
        Upd.reset()
        Upd.running = true
        LinkService.clearInstall()
        refresh()
        Thread {
            val app = applicationContext
            try {
                val latest = WatchPkg.latest()

                // 1. watch app: the newest package (from the site or inside this APK) over the open link
                val canBt = app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                if (!LinkService.running && !canBt) {
                    Upd.watchPhase = Upd.WATCH_NOT_CONNECTED
                } else {
                    val pkg = WatchPkg.candidate(app, latest)
                    val info = WatchPkg.check(pkg)
                    if (info == null) {
                        Upd.watchPhase = Upd.WATCH_ERROR
                        Upd.watchErr = "badpkg"
                    } else {
                        Upd.watchVer = info.version
                        if (!LinkService.running) {
                            runCatching { app.startForegroundService(Intent(app, LinkService::class.java)) }
                        }
                        LinkService.clearInstall()
                        LinkService.requestInstall(pkg)
                        Upd.watchPhase = Upd.WATCH_WORKING
                        Upd.pct = 0
                        val t0 = System.currentTimeMillis()
                        var linked = false
                        while (true) {
                            val phase = LinkService.installPhase
                            if (phase == LinkService.INST_RUNNING) {
                                linked = true
                                Upd.pct = (LinkService.installProgress * 100).toInt().coerceIn(0, 100)
                            }
                            if (phase == LinkService.INST_DONE) { Upd.watchPhase = Upd.WATCH_DONE; Upd.pct = 100; break }
                            if (phase == LinkService.INST_UP_TO_DATE) { Upd.watchPhase = Upd.WATCH_SAME; Upd.pct = 100; break }
                            if (phase == LinkService.INST_ERROR) { Upd.watchPhase = Upd.WATCH_ERROR; Upd.watchErr = LinkService.installDetail.ifEmpty { "watch" }; break }
                            val el = System.currentTimeMillis() - t0
                            if (!linked && el > 15_000) { Upd.watchPhase = Upd.WATCH_NOT_CONNECTED; LinkService.cancelWaitingInstall(); break }
                            if (el > 240_000) { Upd.watchPhase = Upd.WATCH_ERROR; Upd.watchErr = "timeout"; LinkService.cancelWaitingInstall(); break }
                            Thread.sleep(150)
                        }
                    }
                }

                // 2. phone app: download the newer APK and let Android's own installer confirm it
                val own = PhoneUpdate.appVersion(app)
                val meta = latest?.phone
                Upd.pct = 0
                when {
                    latest == null -> Upd.phonePhase = Upd.PHONE_OFFLINE
                    meta == null || meta.version <= own -> Upd.phonePhase = Upd.PHONE_SAME
                    !PhoneUpdate.canInstall(app) -> Upd.phonePhase = Upd.PHONE_NEED_PERM
                    else -> {
                        Upd.phonePhase = Upd.PHONE_DOWNLOADING
                        try {
                            val apk = PhoneUpdate.download(app, meta) { p -> Upd.pct = p }
                            Upd.pct = 100
                            PhoneUpdate.startInstall(app, apk)
                            Upd.phonePhase = Upd.PHONE_PROMPT
                        } catch (e: Exception) {
                            Upd.phonePhase = Upd.PHONE_ERROR
                            Upd.phoneErr = e.message ?: "phone"
                        }
                    }
                }
            } catch (e: Exception) {
                if (Upd.watchPhase == Upd.WATCH_PENDING || Upd.watchPhase == Upd.WATCH_WORKING) {
                    Upd.watchPhase = Upd.WATCH_ERROR
                    Upd.watchErr = "error"
                }
                if (Upd.phonePhase == Upd.PHONE_PENDING || Upd.phonePhase == Upd.PHONE_DOWNLOADING) {
                    Upd.phonePhase = Upd.PHONE_ERROR
                    Upd.phoneErr = "error"
                }
            } finally {
                Upd.running = false
            }
        }.start()
    }

    /** Sends one demo message through the link, so the alert screen can be tried without waiting for a real notification. */
    private fun sendTest() {
        if (!LinkService.running) {
            Toast.makeText(this, s("test_need"), Toast.LENGTH_SHORT).show()
            return
        }
        val lang = Settings.lang
        LinkService.submit(OutMsg("app.watchrepliesx.test", "test", L.t(lang, "test_sender"), L.t(lang, "test_text"), null))
        Toast.makeText(this, s("test_sent"), Toast.LENGTH_SHORT).show()
    }

    private fun openQuickDialog() {
        val lang = Settings.lang
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(6f), dp(20f), dp(4f))
        }
        val edits = ArrayList<EditText>()
        for (i in 0..5) {
            val e = EditText(this).apply {
                setText(Settings.quick(lang, i))
                hint = L.t(lang, "quick_reply", i + 1)
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT
                setTextColor(colorText)
                setHintTextColor(colorDim)
                textSize = 15f
            }
            box.addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6f) })
            edits += e
        }
        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle(L.t(lang, "quick_dialog", L.native[lang]))
            .setView(scroll)
            .setPositiveButton(L.t(lang, "save")) { _, _ ->
                for (i in 0..5) {
                    var v = edits[i].text.toString().trim().replace("|", " ").replace("\n", " ")
                    if (v.isEmpty()) v = L.quick[lang][i]
                    Settings.setQuick(lang, i, utf8Cut(v, 44))
                }
                LinkService.pushSettings()
                refreshQuick()
            }
            .setNegativeButton(L.t(lang, "cancel"), null)
            .show()
    }

    // ---- drawing state ----

    private fun refreshQuick() {
        val lang = Settings.lang
        for (i in 0 until quickRows.size) {
            quickRows[i].text = "${i + 1}.  ${Settings.quick(lang, i)}"
        }
    }

    /** Two lines under the update button: what happened to the watch app and to the phone app. */
    private fun updateText(): String {
        val idle = !Upd.running && !PhoneUpdate.installing && Upd.watchPhase == Upd.WATCH_PENDING && Upd.phonePhase == Upd.PHONE_PENDING
        if (idle) return s("upd_idle")
        val w = when (Upd.watchPhase) {
            Upd.WATCH_PENDING -> s("upd_wait_w")
            Upd.WATCH_WORKING -> s("upd_working_w", Upd.pct)
            Upd.WATCH_DONE -> s("upd_done_w", Upd.watchVer)
            Upd.WATCH_SAME -> s("upd_same_w", Upd.watchVer)
            Upd.WATCH_NOT_CONNECTED -> s("upd_notconn_w")
            Upd.WATCH_ERROR -> s("upd_err_w") + updateErr(Upd.watchErr)
            else -> ""
        }
        val p = when (Upd.phonePhase) {
            Upd.PHONE_PENDING -> s("upd_wait_p")
            Upd.PHONE_DOWNLOADING -> s("upd_dl_p", Upd.pct)
            Upd.PHONE_PROMPT -> s("upd_prompt_p")
            Upd.PHONE_SAME -> s("upd_same_p", PhoneUpdate.appVersion(this))
            Upd.PHONE_OFFLINE -> s("upd_offline_p")
            Upd.PHONE_NEED_PERM -> s("upd_perm_p")
            Upd.PHONE_ERROR -> s("upd_err_p") + updateErr(Upd.phoneErr)
            else -> ""
        }
        return listOf(w, p).filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun updateErr(code: String): String = when {
        code == "net" -> s("err_net")
        code == "sha" || code == "size" || code == "apk" -> s("err_file")
        code == "cancel" -> s("err_cancel")
        code == "install" || code == "confirm" -> s("err_install")
        code == "perm" -> s("err_perm")
        code == "busy" -> s("err_busy")
        code == "noslot" -> s("err_noslot")
        code == "stub" -> s("err_stub")
        code == "service" -> s("err_service")
        code == "badpkg" -> s("err_badpkg")
        code == "timeout" -> s("err_timeout")
        code.startsWith("refused") -> s("err_refused", code)
        else -> s("err_unknown", code)
    }

    private fun refresh() {
        val running = LinkService.running
        val connected = running && LinkService.status == "conn"
        statusView?.text = if (running) s("service_on") else s("service_off")
        (statusDot?.background as? GradientDrawable)?.setColor(if (running && connected) colorGreen else if (running) colorOrange else colorDim)
        statusSub?.text = LinkService.statusText(ui.lang)
        connBtn?.text = if (running) s("disconnect_btn") else s("conn_btn")
        val granted = notifGranted()
        notifBtn?.text = if (granted) s("notif_on") else s("notif_off")
        notifBtn?.setTextColor(if (granted) colorGreen else colorOrange)

        // ---- one-button update (watch + phone) ----
        if (Upd.phonePhase == Upd.PHONE_PROMPT) {
            when (PhoneUpdate.lastStatus) {
                PackageInstaller.STATUS_FAILURE -> {
                    Upd.phonePhase = Upd.PHONE_ERROR
                    Upd.phoneErr = if (PhoneUpdate.lastMessage.contains("ABORT", true)) "cancel" else "install"
                }
                PackageInstaller.STATUS_SUCCESS -> Upd.phonePhase = Upd.PHONE_SAME
                else -> {}
            }
        }
        val busy = Upd.running || PhoneUpdate.installing || Upd.phonePhase == Upd.PHONE_PROMPT
        installBar?.visibility = if (Upd.running || PhoneUpdate.installing) View.VISIBLE else View.GONE
        installBar?.progress = Upd.pct.coerceIn(0, 100)
        installInfo?.text = updateText()
        val bad = !busy && (
            Upd.watchPhase == Upd.WATCH_ERROR || Upd.phonePhase == Upd.PHONE_ERROR ||
                Upd.watchPhase == Upd.WATCH_NOT_CONNECTED || Upd.phonePhase == Upd.PHONE_NEED_PERM || Upd.phonePhase == Upd.PHONE_OFFLINE
            )
        val done = !busy && !bad && (Upd.watchPhase != Upd.WATCH_PENDING || Upd.phonePhase != Upd.PHONE_PENDING)
        installInfo?.setTextColor(if (bad) colorRed else if (done) colorGreen else colorDim)
        installBtn?.alpha = if (busy) 0.55f else 1f
        installBtn?.text = if (busy) s("upd_busy") else s("upd_btn")

        refreshQuick()
        logView?.text = LinkService.logs().asReversed().take(14).joinToString("\n")
    }
}
