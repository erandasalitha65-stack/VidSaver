package lk.vidsaver.app

import android.content.Context

/** Sinhala / English text. */
object L {
    var si = true
        private set

    fun load(c: Context) {
        si = prefs(c).getBoolean("si", true)
    }

    fun toggle(c: Context) {
        si = !si
        prefs(c).edit().putBoolean("si", si).apply()
    }

    fun prefs(c: Context) = c.getSharedPreferences("vidsaver", Context.MODE_PRIVATE)!!

    fun t(sinhala: String, english: String) = if (si) sinhala else english
}
