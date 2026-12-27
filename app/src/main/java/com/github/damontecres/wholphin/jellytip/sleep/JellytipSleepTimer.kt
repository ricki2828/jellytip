package com.github.damontecres.wholphin.jellytip.sleep

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Sleep timer / "stop after this episode". Pure rules (clock passed in, unit tested) plus one process-wide holder.
 * The timer only ever STOPS playback: it never opens, reopens or retries a stream. Not persisted: a new process is Off.
 */
object JellytipSleepTimer {
    sealed interface Mode {
        data object Off : Mode

        /** Stop [minutes] after it was set (or last extended). Live and library. */
        data class Minutes(
            val minutes: Int,
            val deadlineMs: Long,
        ) : Mode

        /** Stop when this episode / film ends. Library and IPTV VOD, never live. */
        data object EndOfItem : Mode

        /** Kids: play [left] more episodes after the current one, then stop. */
        data class Episodes(
            val left: Int,
        ) : Mode
    }

    /** A choice in the menu (what the person picks); [Mode] is what is armed. */
    sealed interface Choice {
        val label: String

        data object Off : Choice {
            override val label = "Off"
        }

        data class Min(
            val minutes: Int,
        ) : Choice {
            override val label get() = "$minutes minutes"
        }

        data class End(
            val film: Boolean,
        ) : Choice {
            override val label get() = if (film) "End of this film" else "End of this episode"
        }

        data class MoreEpisodes(
            val n: Int = KIDS_EPISODES,
        ) : Choice {
            override val label get() = "$n more episodes"
        }
    }

    const val KIDS_EPISODES = 2
    const val NOTICE_MS = 60_000L

    /** Leaving the player cancels the timer, but an episode hand-over (one page replaced by the next) must not. */
    const val GRACE_MS = 4_000L

    /** The most [handOver] waits for the second film's player (its place may take 3 s to read). */
    const val HAND_OVER_MS = 10_000L

    /** What the menu offers. Live: minutes only. Kids (or unknown rules): kids options only. Off is always there so a parent can undo. */
    fun choices(
        kids: Boolean,
        live: Boolean,
        film: Boolean,
    ): List<Choice> =
        buildList {
            add(Choice.Off)
            if (kids) {
                if (!film && !live) add(Choice.MoreEpisodes())
                if (!live) add(Choice.End(film))
            } else {
                add(Choice.Min(30))
                add(Choice.Min(60))
                add(Choice.Min(90))
                if (!live) add(Choice.End(film))
            }
        }

    data class State(
        val mode: Mode = Mode.Off,
    )

    /**
     * How many player pages (hosts) are attached. An episode hand-over can run the old page's dispose AFTER the new page's attach,
     * so leaving is "the count reached zero and stayed there for the grace", never a timestamp.
     */
    class HostCount {
        var count = 0
            private set

        fun attach() {
            count++
        }

        /** True when that was the last host: the caller starts the one grace timer. */
        fun detach(): Boolean {
            count = (count - 1).coerceAtLeast(0)
            return count == 0
        }

        /** The grace ran out: cancel only if nobody came back. */
        fun cancelAfterGrace(): Boolean = count == 0
    }

    /**
     * After a sleep stop NOTHING may open a stream until the person presses a key (guide preview, zap settle, alternates, retune):
     * one-connection rule, nobody is watching. Armed by the stop, cleared by the first real key (MainActivity.dispatchKeyEvent).
     */
    class StreamHold {
        var held = false
            private set

        fun arm() {
            held = true
        }

        /** Any key press: the person is back. Returns true when it released a hold. */
        fun onKey(): Boolean {
            val was = held
            held = false
            return was
        }
    }

    /** A minutes deadline already in the past when a player opens: it is stale (left armed earlier), drop it without stopping anything. */
    fun stale(
        m: Mode,
        now: Long,
    ): Boolean = m is Mode.Minutes && m.deadlineMs <= now

    sealed interface Tick {
        data object None : Tick

        /** [secs] seconds to go: show the quiet notice. */
        data class Notice(
            val secs: Int,
        ) : Tick

        data object Stop : Tick
    }

    fun arm(
        c: Choice,
        now: Long,
    ): Mode =
        when (c) {
            Choice.Off -> Mode.Off
            is Choice.Min -> Mode.Minutes(c.minutes, now + c.minutes * 60_000L)
            is Choice.End -> Mode.EndOfItem
            is Choice.MoreEpisodes -> Mode.Episodes(c.n)
        }

    /** Whole milliseconds left on a minutes timer, else null. */
    fun remainingMs(
        m: Mode,
        now: Long,
    ): Long? = (m as? Mode.Minutes)?.let { (it.deadlineMs - now).coerceAtLeast(0) }

    /** The menu's line while armed. */
    fun status(
        m: Mode,
        now: Long,
        film: Boolean,
    ): String =
        when (m) {
            Mode.Off -> "Off"
            is Mode.Minutes -> {
                val mins = ((m.deadlineMs - now).coerceAtLeast(0) + 59_999) / 60_000
                if (mins <= 1) "Less than a minute left" else "$mins min left"
            }
            Mode.EndOfItem -> if (film) "End of this film" else "End of this episode"
            is Mode.Episodes -> if (m.left == 1) "1 more episode" else "${m.left} more episodes"
        }

    /** The once-a-second look: nothing, the T-60 notice, or stop now. */
    fun tick(
        m: Mode,
        now: Long,
    ): Tick {
        val left = remainingMs(m, now) ?: return Tick.None
        return when {
            left <= 0 -> Tick.Stop
            left <= NOTICE_MS -> Tick.Notice(((left + 999) / 1000).toInt())
            else -> Tick.None
        }
    }

    /** The notice's sentence. */
    fun noticeText(secs: Int): String = (if (secs >= 45) "Stopping in 1 minute." else "Stopping in $secs seconds.") + " Press OK to keep watching."

    /** OK on the notice: the same amount again from now. */
    fun extend(
        m: Mode,
        now: Long,
    ): Mode = if (m is Mode.Minutes) m.copy(deadlineMs = now + m.minutes * 60_000L) else m

    /** Push a minutes deadline forward by [deltaMs] (e.g. while paused for subtitle auto-match). */
    fun shift(
        m: Mode,
        deltaMs: Long,
    ): Mode = if (m is Mode.Minutes && deltaMs > 0L) m.copy(deadlineMs = m.deadlineMs + deltaMs) else m

    /** True while the next episode must not start by itself (no up-next countdown, no auto-play). */
    fun suppressAutoNext(m: Mode): Boolean = m == Mode.EndOfItem || (m is Mode.Episodes && m.left <= 0)

    /** An episode / film ended: stop now, or carry on (a kids count goes down by one). */
    fun itemEnded(m: Mode): Pair<Mode, Boolean> =
        when {
            m == Mode.EndOfItem -> Mode.Off to true
            m is Mode.Episodes && m.left <= 0 -> Mode.Off to true
            m is Mode.Episodes -> Mode.Episodes(m.left - 1) to false
            else -> m to false
        }

    /** Live channels have no sheet of choices: OK on the row steps Off, 30, 60, 90, Off. */
    fun nextLiveChoice(m: Mode): Choice =
        when ((m as? Mode.Minutes)?.minutes) {
            null -> Choice.Min(30)
            30 -> Choice.Min(60)
            60 -> Choice.Min(90)
            else -> Choice.Off
        }

    /**
     * The person pressed Next / picked the next episode themselves: a kids count goes down by one (at zero the next one is not
     * allowed: stop). Minutes and end-of-episode carry on. A convenience for little ones, not a parental lock.
     */
    fun manualNext(m: Mode): Pair<Mode, Boolean> =
        when {
            m is Mode.Episodes && m.left <= 0 -> Mode.Off to true
            m is Mode.Episodes -> Mode.Episodes(m.left - 1) to false
            else -> m to false
        }

    // ---- the process-wide holder (one timer for the person at the TV) ----

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    fun set(
        c: Choice,
        now: Long = System.currentTimeMillis(),
    ) {
        _state.value = _state.value.copy(mode = arm(c, now))
    }

    @Synchronized
    fun off() {
        graceJob?.cancel()
        graceJob = null
        _state.value = State()
    }

    private val hosts = HostCount()
    private val hold = StreamHold()

    /** A sleep timer just stopped the player: no stream may open until a key is pressed. */
    @Synchronized
    fun stoppedBySleep() {
        hold.arm()
        _held.value = true
    }

    private val _held = MutableStateFlow(false)

    /** The hold as a flow: a page whose play() was refused plays once when it turns false. */
    val held: StateFlow<Boolean> get() = _held

    /** True while a sleep stop is waiting for the person's first key. */
    val streamsHeld: Boolean @Synchronized get() = hold.held

    /** Every key press (Activity level): releases the hold. */
    @Synchronized
    fun userKey() {
        if (hold.onKey()) _held.value = false
    }

    /** A user-launched intent (notification tap, deep link, launcher) is a user action too. Never call for anything the app schedules itself. */
    @Synchronized
    fun userLaunched() = userKey()

    private var graceJob: Job? = null
    private var handOverJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** A player page mounted. A deadline already past (armed earlier, left behind) is dropped, never acted on. */
    @Synchronized
    fun attach(now: Long = System.currentTimeMillis()) {
        hosts.attach()
        graceJob?.cancel()
        graceJob = null
        if (handOverJob != null) {
            // A deadline that ran out between two films is not left over from earlier: the next look stops this one
            endHandOver()
        } else if (stale(_state.value.mode, now)) {
            _state.value = State()
        }
    }

    /**
     * One film follows another with a moment without a player (the second one's saved place is read, its page is drawn): the timer
     * runs on until the next player is there, at most [HAND_OVER_MS].
     */
    @Synchronized
    fun handOver() {
        if (_state.value.mode == Mode.Off || handOverJob != null) return
        hosts.attach()
        graceJob?.cancel()
        graceJob = null
        handOverJob =
            scope.launch {
                delay(HAND_OVER_MS)
                endHandOver()
            }
    }

    @Synchronized
    private fun endHandOver() {
        val job = handOverJob ?: return
        handOverJob = null
        job.cancel()
        detach()
    }

    /** A player page went. The last one gone starts ONE process-scope grace timer; if no page came back, the timer is off. */
    @Synchronized
    fun detach() {
        if (hosts.detach() && _state.value.mode != Mode.Off) {
            graceJob?.cancel()
            graceJob =
                scope.launch {
                    delay(GRACE_MS)
                    synchronized(this@JellytipSleepTimer) { if (hosts.cancelAfterGrace()) _state.value = State() }
                }
        }
    }

    fun extendNow(now: Long = System.currentTimeMillis()) {
        _state.value = _state.value.copy(mode = extend(_state.value.mode, now))
    }

    /** Push an armed minutes timer forward after a paused interval (such as auto-match timing). */
    @Synchronized
    fun shiftBy(deltaMs: Long) {
        if (deltaMs <= 0L) return
        _state.value = _state.value.copy(mode = shift(_state.value.mode, deltaMs))
    }

    /** Library / IPTV player: the item ended. True = stop (go back) now. */
    fun onItemEnded(): Boolean {
        val (next, stop) = itemEnded(_state.value.mode)
        // On stop the mode stays until the page's stop path calls off(), so nothing starts the next item in between
        if (!stop) _state.value = _state.value.copy(mode = next)
        return stop
    }

    /** A manual Next: true = stop now instead of advancing (the caller then calls [off] and its stop path). */
    fun onManualNext(): Boolean {
        val (next, stop) = manualNext(_state.value.mode)
        if (!stop) _state.value = _state.value.copy(mode = next)
        return stop
    }

    fun suppressAutoNext(): Boolean = suppressAutoNext(_state.value.mode)

    /** Test hook. */
    internal fun reset() {
        graceJob?.cancel()
        graceJob = null
        handOverJob?.cancel()
        handOverJob = null
        _state.value = State()
        hold.onKey()
        _held.value = false
        while (hosts.count > 0) hosts.detach()
    }
}
