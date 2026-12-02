package com.github.damontecres.wholphin.jellytip

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent

/**
 * Stops a long-press OK from leaking into whatever opens as a result of it: the key-up (and the held key's repeats) used
 * to land on the new page's focused button and click it (a film started after "hold OK -> details").
 * Long-press handlers call [afterRelease] so the page/dialog opens only once the OK key is released.
 * MainActivity feeds every key event through [onKey].
 */
object JellytipInputGuard {
    private const val HELD_FRESH_MS = 1_000L // repeats arrive every ~50-100 ms; older than this means we missed the key-up
    private const val FALLBACK_MS = 1_500L

    // A remote that sends no repeats gives one key-down for the whole hold: "held" can't need a recent event. A missed key-up is
    // ended by the next fresh press or the listener's own watchdog.
    private const val HELD_MAX_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private var lastCenterEvent = 0L
    private var held = false
    private var swallowUntilUp = false
    private var pending: (() -> Unit)? = null
    private val fallback =
        Runnable {
            // Key-up never arrived: open now, but swallow the rest of this press
            if (held) swallowUntilUp = true
            runPending()
        }

    private fun isCenter(code: Int) =
        code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A

    /** Observe only; never consumes. Call first thing in dispatchKeyEvent. */
    fun onKey(event: KeyEvent) {
        if (!isCenter(event.keyCode)) return
        val now = SystemClock.uptimeMillis()
        // a repeatCount-0 down while OK is held and its last event is recent: a second down of the same press (some remotes send
        // those), not a new press
        duplicateDown = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && held && now - lastCenterEvent < HELD_FRESH_MS
        lastCenterEvent = now
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // A fresh press while a hold-until-release is waiting: its key-up was missed, end that hold now
                if (event.repeatCount == 0 && !duplicateDown && onRelease != null) runOnRelease()
                held = true
            }

            KeyEvent.ACTION_UP -> {
                held = false
                // Let this key-up finish dispatching to the card first, then open the destination
                if (pending != null) handler.post { runPending() }
                if (onRelease != null) handler.post { runOnRelease() }
            }
        }
    }

    private var onRelease: (() -> Unit)? = null

    /**
     * True while the OK event being dispatched is a repeatCount-0 DOWN that duplicates the press already held (set by [onKey],
     * first thing in dispatchKeyEvent, so key handlers further down the chain see it for the current event).
     */
    var duplicateDown = false
        private set

    private fun runOnRelease() {
        val action = onRelease ?: return
        onRelease = null
        action()
    }

    /** OK is down right now (a recent key event of a press whose key-up has not come). */
    fun isHeld(): Boolean = held && SystemClock.uptimeMillis() - lastCenterEvent < HELD_MAX_MS

    /**
     * The rest of the OK press now in progress (its repeats and key-up) is consumed here, so it never reaches the page that opened
     * under it. No-op when OK is not held.
     */
    fun swallowRestOfPress() {
        if (isHeld()) swallowUntilUp = true
    }

    /**
     * Push-to-talk from a hold that started somewhere else (the sidebar's Search item): [action] runs once, when the OK press now in
     * progress is released (or a new press shows its key-up was missed); the rest of the press is swallowed. False (and nothing is
     * kept) when OK is not held.
     */
    fun holdUntilRelease(action: () -> Unit): Boolean {
        if (!isHeld()) return false
        swallowUntilUp = true
        onRelease = action
        return true
    }

    /**
     * True for center/enter/A events that must be consumed: after the fallback fired while OK was still held, the
     * remaining repeats and the key-up are swallowed so they never reach the page that just opened.
     */
    fun shouldSwallow(event: KeyEvent): Boolean {
        if (!swallowUntilUp || !isCenter(event.keyCode)) return false
        // A fresh press (not a repeat) means the old key-up was missed: stop swallowing
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !duplicateDown) {
            swallowUntilUp = false
            return false
        }
        if (event.action == KeyEvent.ACTION_UP) swallowUntilUp = false
        return true
    }

    /** Run [action] now, or, if OK is currently held, right after it is released (at most [FALLBACK_MS] later). */
    fun afterRelease(action: () -> Unit) {
        val stillHeld = held && SystemClock.uptimeMillis() - lastCenterEvent < HELD_FRESH_MS
        if (!stillHeld) {
            action()
            return
        }
        pending = action
        handler.removeCallbacks(fallback)
        handler.postDelayed(fallback, FALLBACK_MS)
    }

    private fun runPending() {
        handler.removeCallbacks(fallback)
        val action = pending ?: return
        pending = null
        held = false
        action()
    }
}
