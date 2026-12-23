package com.github.damontecres.wholphin.jellytip.debug

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * MEASURING BUILD ONLY, never merged (23-Dec-2026): what each layer of the film page costs on the living-room Chromecast.
 *
 * Asleep unless a deep link carries `jtLab` (switches, comma separated, or `new`) and `jtUntil`, the wall-clock second it ends
 * (at most two minutes ahead; Android can hand an old link back days later). Until then, in this process only, the switches
 * apply and the page is silent and sends no taste signal. `oldscrims,oldbackdrop` = the page as it was before the fix.
 * `no…` leaves a layer out, to see its cost.
 */
object JtFilmLab {
    private const val TAG = "JtFilmLab"
    private val main = Handler(Looper.getMainLooper())
    private var number = 0

    /** Null = asleep. */
    private var switches by mutableStateOf<Set<String>?>(null)

    val active: Boolean
        get() = switches != null

    fun on(key: String): Boolean = switches?.contains(key) == true

    fun fromIntent(intent: Intent?) {
        val raw = intent?.getStringExtra("jtLab") ?: return
        val left = intent.getLongExtra("jtUntil", 0L) * 1000L - System.currentTimeMillis()
        if (left !in 1..120_000L) return
        val n = ++number
        switches = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        Log.i(TAG, "armed $switches")
        main.postDelayed({
            if (n == number) {
                switches = null
                Log.i(TAG, "asleep")
            }
        }, left)
    }

    fun note(what: String) {
        if (active) Log.i(TAG, what)
    }
}
