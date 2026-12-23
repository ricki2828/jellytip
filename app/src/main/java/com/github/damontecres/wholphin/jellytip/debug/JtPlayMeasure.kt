package com.github.damontecres.wholphin.jellytip.debug

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics

/**
 * TEST BUILD ONLY (23-Dec-2026, card b_0682a64e4ed8 B4): what the Play moment costs on the living-room Chromecast.
 *
 * Asleep unless a deep link carries `jtMeasure` = `with` or `without` and `jtUntil`, the wall-clock second it ends (Android keeps
 * a task's first link and hands it back days later: a link past its second is dead). Until then, in this process only: `without`
 * plays as the app did before the moment, both are silent and tell the server nothing about what was played, and each Play
 * writes its times and frames to logcat (tag `JtMeasure`). Nothing is stored and no setting changes.
 */
object JtPlayMeasure {
    private const val TAG = "JtMeasure"
    private const val EXTRA = "jtMeasure"
    private const val EXTRA_UNTIL = "jtUntil"
    private const val WINDOW_MS = 120_000L
    private const val FRAMES_MS = 2_600L

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var until = 0L

    @Volatile
    private var without = false

    @Volatile
    private var startedAt = 0L
    private var number = 0
    private val frames = ArrayList<String>(256)

    /** A measuring link was opened less than [WINDOW_MS] ago and has not ended: be silent and report nothing. */
    val active: Boolean
        get() = SystemClock.uptimeMillis() < until

    /** This Play goes without the moment. */
    val plain: Boolean
        get() = active && without

    fun fromIntent(intent: Intent?) {
        val how = intent?.getStringExtra(EXTRA) ?: return
        if (how != "with" && how != "without") return
        val left = intent.getLongExtra(EXTRA_UNTIL, 0L) * 1000L - System.currentTimeMillis()
        if (left !in 1..WINDOW_MS) return
        without = how == "without"
        until = SystemClock.uptimeMillis() + left
        Log.i(TAG, "armed $how")
    }

    /** Play was accepted: every time below counts from here; [JellytipNavGate.lastOkAt] is the key itself. */
    fun start() {
        if (!active) return
        val now = SystemClock.uptimeMillis()
        val n = ++number
        synchronized(frames) { frames.clear() }
        startedAt = now
        Log.i(TAG, "#$n start ${if (without) "without" else "with"} okBefore=${now - JellytipNavGate.lastOkAt}")
        main.postDelayed({
            val all = synchronized(frames) { frames.toList() }
            // at:total:gpu in ms from the start, then the reports lost before this one; short lines, or logcat cuts them
            all.chunked(60).forEachIndexed { i, part -> Log.i(TAG, "#$n frames$i ${part.joinToString(" ")}") }
            Log.i(TAG, "#$n framesEnd ${all.size}")
        }, FRAMES_MS)
    }

    fun mark(what: String) {
        if (!active || startedAt == 0L) return
        Log.i(TAG, "#$number $what +${SystemClock.uptimeMillis() - startedAt}")
    }

    /** From the frame listener (its own thread). */
    fun onFrame(
        m: FrameMetrics,
        missed: Int,
    ) {
        val from = startedAt
        if (from == 0L || !active || SystemClock.uptimeMillis() - from > FRAMES_MS + 400) return
        // Subtract as Long: uptime in ms does not fit a Float
        val at = (m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) - from * 1_000_000L) / 1_000_000f
        if (at < -20f || at > FRAMES_MS) return
        val total = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000f
        val gpu = if (android.os.Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.GPU_DURATION) / 1_000_000f else 0f
        val line = String.format(java.util.Locale.US, "%.1f:%.1f:%.1f:%d", at, total, gpu, missed)
        synchronized(frames) { frames += line }
    }
}
