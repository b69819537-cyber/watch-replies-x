// Small persistent settings: one language for the phone app and the watch, watch theme and vibration, and the six
// quick replies of the chosen language.
package app.watchrepliesx

import android.content.Context
import android.content.SharedPreferences

object Settings {
    private var p: SharedPreferences? = null

    fun init(c: Context) {
        if (p == null) p = c.applicationContext.getSharedPreferences("watch_replies", Context.MODE_PRIVATE)
    }

    private fun prefs(): SharedPreferences = p ?: throw IllegalStateException("Settings.init was not called")

    /**
     * Language of the whole app (phone UI, watch UI, quick replies, logs): index into L.codes.
     * Version 2 stored two separate switches (ui_en, watch_en); they are read while no language is saved yet.
     */
    var lang: Int
        get() {
            val pr = prefs()
            if (pr.contains("lang")) return pr.getInt("lang", 0).coerceIn(0, L.COUNT - 1)
            return if (pr.getBoolean("ui_en", false) || pr.getBoolean("watch_en", false)) 1 else 0
        }
        set(v) = prefs().edit().putInt("lang", v.coerceIn(0, L.COUNT - 1)).apply()

    /** Colour theme of the watch app: 0 Midnight, 1 Ocean, 2 Emerald, 3 Violet, 4 Sunset, 5 Mono. */
    var theme: Int
        get() = prefs().getInt("watch_theme", 0).coerceIn(0, 5)
        set(v) = prefs().edit().putInt("watch_theme", v.coerceIn(0, 5)).apply()

    /** Vibration of the watch app on new messages and taps. */
    var vib: Boolean
        get() = prefs().getBoolean("watch_vib", true)
        set(v) = prefs().edit().putBoolean("watch_vib", v).apply()

    /** Quick reply `i` of language `lang`; the default comes from L.quick[lang] until the user changes it. */
    fun quick(lang: Int, i: Int): String {
        val l = lang.coerceIn(0, L.COUNT - 1)
        val d = L.quick[l][i.coerceIn(0, 5)]
        return prefs().getString(key(l, i), d) ?: d
    }

    fun setQuick(lang: Int, i: Int, v: String) {
        prefs().edit().putString(key(lang.coerceIn(0, L.COUNT - 1), i), v).apply()
    }

    fun resetQuick(lang: Int) {
        val l = lang.coerceIn(0, L.COUNT - 1)
        val e = prefs().edit()
        for (i in 0..5) e.remove(key(l, i))
        e.apply()
    }

    private fun key(lang: Int, i: Int) = "q_${L.codes[lang]}_$i"
}
