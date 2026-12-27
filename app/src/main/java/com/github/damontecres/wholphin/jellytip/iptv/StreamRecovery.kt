package com.github.damontecres.wholphin.jellytip.iptv

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * Graceful stream recovery (web lib/streamRecovery.ts, 80f3dd1b + review fixes 34edc0e1 efbf8366 28cbde25), for live
 * channels and IPTV films alike. A pure state machine: step() returns effects the player runs, it never talks to the
 * network. The single-connection guarantee lives here: an `Open` effect is only emitted once the old stream is
 * confirmed released (conn == CLOSED), and after a grace gap. Tested in StreamRecoveryTest.
 *
 *   playing -> stalled -> reconnecting (attempt k of max, backoff) -> switched (live TS -> HLS) -> failed
 */
object StreamRecovery {
    const val MAX_ATTEMPTS = 4
    const val SWITCH_ATTEMPTS = 2
    const val BACKOFF_BASE_MS = 1_000L
    const val BACKOFF_CAP_MS = 8_000L

    /** Continuous playback needed before earlier attempts are forgiven. */
    const val STABLE_MS = 20_000L

    /** "Keep waiting" silences stall escalation this long. */
    const val QUIET_MS = 60_000L

    /** Live: no picture moving this long = a stall; another 5 s of it = a fault (reconnect). */
    const val LIVE_STALL_MS = 10_000L
    const val LIVE_FAULT_MS = 15_000L

    /** VOD / catch-up: show the calm "buffering" line after this long in STATE_BUFFERING. */
    const val VOD_STALL_MS = 10_000L

    /** VOD / catch-up: reconnect only after this long without buffered-position or byte growth. */
    const val VOD_IDLE_MS = 30_000L

    /** VOD / catch-up: absolute limit for one buffering freeze even while bytes trickle in. */
    const val VOD_MAX_BUFFER_MS = 90_000L

    /** Playback position jump during buffering that counts as a seek (ms). */
    const val SEEK_JUMP_MS = 1_000L
    const val RETRY_DEBOUNCE_MS = 1_500L

    /** After releasing a stream, wait this long before opening another (provider-side grace). */
    const val GRACE_MS = 750L

    /** A 409 on a recovery open gets one more attempt after this long before it counts as blocked. */
    const val BUSY_RETRY_MS = 3_000L

    enum class Phase { PLAYING, STALLED, RECONNECTING, SWITCHED, FAILED, DENIED, BLOCKED, ENDED }

    enum class Conn { HELD, RELEASING, CLOSED, OPENING }

    /** Why a stream will not be retried by itself (manual Retry stays available). */
    enum class Denied { AUTH, DENIED, MISSING, NOCATCHUP, LINK, RATE }

    data class State(
        val phase: Phase = Phase.PLAYING,
        val live: Boolean,
        val attempt: Int = 0,
        val max: Int = MAX_ATTEMPTS,
        /** "ts" or "m3u8" (live only switches to HLS once TS attempts are spent). */
        val format: String = "ts",
        val switched: Boolean = false,
        val conn: Conn = Conn.HELD,
        val offline: Boolean = false,
        /** Recovered but not yet stable: a new fault keeps counting attempts instead of starting over. */
        val unstable: Boolean = false,
        val reason: Denied? = null,
        val busyRetried: Boolean = false,
        val lastRetryAt: Long? = null,
        /** A (re)open waiting for the release, the network, or the screen (ms delay). */
        val wantDelayMs: Long? = null,
        /** VOD / catch-up position to resume at (s); null for live (live edge). */
        val resumeAt: Long? = null,
    )

    sealed interface Event {
        data class Stall(
            val pos: Long,
        ) : Event

        data class Fault(
            val pos: Long,
            val canHls: Boolean,
        ) : Event

        data object Busy : Event

        data class RetryNow(
            val pos: Long,
            val now: Long,
        ) : Event

        data class Fatal(
            val reason: Denied,
        ) : Event

        data object Opened : Event

        data object Recovered : Event

        data object Stable : Event

        data object Released : Event

        data object Offline : Event

        data object Online : Event

        data object Cancel : Event
    }

    sealed interface Effect {
        data object Release : Effect

        data object CancelTimers : Effect

        data class Open(
            val delayMs: Long,
            val resumeAt: Long?,
            val format: String,
        ) : Effect

        data object Exit : Effect
    }

    data class Step(
        val state: State,
        val effects: List<Effect>,
    )

    fun backoffMs(attempt: Int): Long = min(BACKOFF_CAP_MS, BACKOFF_BASE_MS shl max(0, attempt - 1).coerceAtMost(20))

    private fun active(s: State) = s.phase == Phase.STALLED || s.phase == Phase.RECONNECTING || s.phase == Phase.SWITCHED

    /** Mutable working copy for one step. */
    private class W(
        var s: State,
    ) {
        val fx = ArrayList<Effect>()

        fun maybeOpen() {
            val d = s.wantDelayMs ?: return
            if (s.conn != Conn.CLOSED || s.offline || s.phase == Phase.FAILED || s.phase == Phase.ENDED || s.phase == Phase.BLOCKED) return
            fx += Effect.Open(d, if (s.live) null else s.resumeAt, s.format)
            s = s.copy(conn = Conn.OPENING, wantDelayMs = null)
        }

        fun release() {
            if (s.conn == Conn.HELD || s.conn == Conn.OPENING) {
                fx += Effect.Release
                s = s.copy(conn = Conn.RELEASING)
            }
        }

        /** Queue an open after [delayMs]; the old stream is released first. */
        fun reopen(delayMs: Long) {
            val hadStream = s.conn == Conn.HELD || s.conn == Conn.OPENING
            s = s.copy(wantDelayMs = if (hadStream) max(delayMs, GRACE_MS) else delayMs)
            release()
            maybeOpen()
        }

        fun stopAll(phase: Phase) {
            s = s.copy(phase = phase, wantDelayMs = null)
            fx += Effect.CancelTimers
            release()
        }

        fun nextAttempt(canHls: Boolean) {
            // Offline failures don't use up attempts: wait for the network and try the same one again
            if (s.offline) {
                s = s.copy(attempt = max(1, s.attempt), phase = if (s.switched) Phase.SWITCHED else Phase.RECONNECTING)
                return reopen(0)
            }
            if (s.attempt < s.max) {
                s = s.copy(attempt = s.attempt + 1, phase = if (s.switched) Phase.SWITCHED else Phase.RECONNECTING)
                return reopen(backoffMs(s.attempt))
            }
            if (!s.switched && s.live && s.format == "ts" && canHls) {
                s = s.copy(switched = true, format = "m3u8", attempt = 1, max = SWITCH_ATTEMPTS, phase = Phase.SWITCHED)
                return reopen(0)
            }
            stopAll(Phase.FAILED)
        }

        fun begin(e: Event.Fault) {
            val resume = if (s.live) null else if (s.phase == Phase.STALLED && s.resumeAt != null) s.resumeAt else e.pos.takeIf { it > 5 }
            s = s.copy(resumeAt = resume, attempt = 0, max = MAX_ATTEMPTS, switched = false)
            nextAttempt(e.canHls)
        }
    }

    fun step(
        prev: State,
        e: Event,
    ): Step {
        val w = W(prev)
        val s0 = prev
        if (s0.phase == Phase.ENDED || (s0.phase == Phase.BLOCKED && e !is Event.RetryNow)) {
            if (e == Event.Released && s0.conn == Conn.RELEASING) w.s = s0.copy(conn = Conn.CLOSED)
            return Step(w.s, w.fx)
        }
        when (e) {
            is Event.Stall ->
                if (s0.phase == Phase.PLAYING) {
                    w.s = s0.copy(phase = Phase.STALLED, resumeAt = if (!s0.live && e.pos > 5) e.pos else s0.resumeAt)
                }
            is Event.Fault ->
                when {
                    (s0.phase == Phase.PLAYING || s0.phase == Phase.STALLED) && s0.unstable -> {
                        w.s = s0.copy(resumeAt = if (!s0.live && e.pos > 5) e.pos else s0.resumeAt, unstable = false)
                        w.nextAttempt(e.canHls)
                    }
                    s0.phase == Phase.PLAYING || s0.phase == Phase.STALLED -> w.begin(e)
                    s0.phase == Phase.RECONNECTING || s0.phase == Phase.SWITCHED -> {
                        // a failure while an attempt is already being released / queued is the same failure
                        if (s0.conn != Conn.RELEASING && s0.conn != Conn.CLOSED) w.nextAttempt(e.canHls)
                    }
                    else -> {}
                }
            Event.Busy ->
                if (!s0.busyRetried && (s0.phase == Phase.RECONNECTING || s0.phase == Phase.SWITCHED)) {
                    w.s = s0.copy(busyRetried = true)
                    w.reopen(BUSY_RETRY_MS)
                } else {
                    w.stopAll(Phase.BLOCKED)
                }
            is Event.RetryNow -> {
                // mashing Retry must not flood /play: ignore while an open is in flight and within the debounce window
                if (s0.conn == Conn.OPENING || (s0.lastRetryAt != null && e.now - s0.lastRetryAt < RETRY_DEBOUNCE_MS)) return Step(s0, emptyList())
                w.s =
                    s0.copy(
                        lastRetryAt = e.now,
                        reason = null,
                        busyRetried = false,
                        resumeAt = if (s0.live) null else e.pos.takeIf { it > 5 } ?: s0.resumeAt,
                        attempt = 1,
                        max = MAX_ATTEMPTS,
                        switched = false,
                        unstable = false,
                        phase = Phase.RECONNECTING,
                        format = if (s0.live) "ts" else s0.format,
                    )
                w.fx += Effect.CancelTimers
                w.reopen(0)
            }
            Event.Opened -> if (s0.conn == Conn.OPENING) w.s = s0.copy(conn = Conn.HELD)
            Event.Recovered ->
                if (active(s0) && s0.conn == Conn.HELD) {
                    // attempts are only forgiven after STABLE_MS of continuous playback ("Stable")
                    w.s = s0.copy(phase = Phase.PLAYING, unstable = s0.attempt > 0, busyRetried = false, resumeAt = null)
                }
            Event.Stable -> if (s0.phase == Phase.PLAYING && s0.unstable) w.s = s0.copy(unstable = false, attempt = 0, max = MAX_ATTEMPTS)
            Event.Released ->
                // only the release we asked for counts; a stale one must never close a stream that is held
                if (s0.conn == Conn.RELEASING) {
                    w.s = s0.copy(conn = Conn.CLOSED)
                    w.maybeOpen()
                }
            Event.Offline -> {
                w.s = s0.copy(offline = true)
                w.fx += Effect.CancelTimers
                if (s0.wantDelayMs != null) {
                    w.s = w.s.copy(wantDelayMs = GRACE_MS)
                } else if (s0.conn == Conn.OPENING) {
                    w.s = w.s.copy(wantDelayMs = GRACE_MS)
                    w.release()
                }
            }
            Event.Online ->
                if (s0.offline) {
                    w.s = s0.copy(offline = false, wantDelayMs = s0.wantDelayMs?.let { GRACE_MS })
                    w.maybeOpen()
                }
            is Event.Fatal -> {
                w.s = s0.copy(reason = e.reason)
                w.stopAll(Phase.DENIED)
            }
            Event.Cancel -> {
                w.stopAll(Phase.ENDED)
                w.fx += Effect.Exit
            }
        }
        return Step(w.s, w.fx)
    }

    /** Calm line for the screen; null while playing normally. Never an error code. */
    fun copy(s: State): String? =
        when (s.phase) {
            Phase.STALLED -> "Stream is buffering…"
            Phase.RECONNECTING, Phase.SWITCHED ->
                when {
                    s.offline -> "You're offline. Waiting for a connection…"
                    s.phase == Phase.SWITCHED && s.attempt <= 1 && s.conn != Conn.HELD -> "Switched to a backup stream"
                    else -> "Reconnecting… (${s.attempt} of ${s.max})"
                }
            Phase.DENIED ->
                when (s.reason) {
                    Denied.AUTH -> "The provider refused the login. Check it in Settings → Live TV / IPTV."
                    Denied.DENIED -> "This stream isn't available to this account."
                    Denied.MISSING -> "This stream couldn't be found."
                    Denied.NOCATCHUP -> "This channel has no catch-up for that time."
                    Denied.LINK -> "The stream link is no longer valid. Retry to get a fresh one."
                    Denied.RATE -> "The provider is limiting connections; try again in a minute."
                    null -> "This stream can't be played right now."
                }
            Phase.FAILED -> if (s.live) "This channel isn't responding. Try another channel or retry." else "This stream isn't responding. Try again or go back."
            else -> null
        }

    /** Final refusals: never put on the backoff. null = not a permanent refusal. */
    fun permanentReason(
        status: Int,
        code: String?,
    ): Denied? =
        when {
            code == "provider_auth" -> Denied.AUTH
            code == "no_catchup" -> Denied.NOCATCHUP
            code == "bad_token" || code == "expired" || code == "stale" || status == 410 -> Denied.LINK
            status == 429 -> Denied.RATE
            status == 401 || status == 403 -> Denied.DENIED
            status == 404 -> Denied.MISSING
            else -> null
        }

    /** The failed-stream memory reason for a denial (only the stream's own fault is reported). */
    fun deniedFailReason(r: Denied?): String? =
        when (r) {
            Denied.MISSING -> "open_failed"
            // A bare 401/403 is sign-in / permission (ours), never the stream's fault
            else -> null
        }

    /**
     * Live stall: show "buffering" only while meant to play and not within the quiet window. The [lastMoveMs] is the
     * last time the picture moved (or the stream was opened).
     */
    fun shouldSurfaceStall(
        nowMs: Long,
        lastMoveMs: Long,
        thresholdMs: Long,
        paused: Boolean,
        quietUntilMs: Long,
    ): Boolean = !paused && nowMs - lastMoveMs >= thresholdMs && nowMs > quietUntilMs

    /**
     * State of the stall watchdog across 1 s polls ([watchStall]). Pure: the caller supplies the clock [nowMs],
     * buffering state, and (for VOD / catch-up) position, buffered position and cumulative bytes loaded.
     */
    data class StallWatch(
        /** When the current buffering spell began (ms); null while not buffering. */
        val sinceMs: Long? = null,
        /** Last time VOD / catch-up showed buffered-position or byte growth (ms); null while not buffering. */
        val lastProgressMs: Long? = null,
        /** Last observed buffered position (ms); tracks growth and re-baselines if a seek jumps it back. */
        val lastBufferedMs: Long = 0L,
        /** Last observed cumulative bytes loaded during this spell. */
        val lastBytesLoaded: Long = 0L,
        /** Playback position when this buffering spell began (ms), to spot a seek mid-buffer. */
        val lastPositionMs: Long = 0L,
        /** Whether the calm "Stream is buffering…" notice has been shown for this spell. */
        val stallShown: Boolean = false,
        /** Whether the server "stall" outcome has been reported for this spell. */
        val stallReported: Boolean = false,
    )

    data class StallDecision(
        val state: StallWatch,
        val showStall: Boolean = false,
        val clearStall: Boolean = false,
        val reportStall: Boolean = false,
        val fault: Boolean = false,
    )

    /**
     * One tick of the stall watchdog.
     * - Live: unchanged — calm "buffering" line at [LIVE_STALL_MS] (10 s), report + reconnect at [LIVE_FAULT_MS] (15 s).
     * - Films / episodes / catch-up: calm "buffering" line at [VOD_STALL_MS] (10 s); report "stall" once per freeze at
     *   [VOD_IDLE_MS] (30 s) even when data still arrives; reconnect when neither [bufferedMs] nor [bytesLoaded] has
     *   grown for [idleMs] (default [VOD_IDLE_MS], 30 s) or the freeze reaches [VOD_MAX_BUFFER_MS] (90 s). Pause or a
     *   seek resets the spell; a backward jump in [bufferedMs] re-baselines so subsequent growth from the lower position
     *   still counts.
     */
    fun watchStall(
        prev: StallWatch,
        nowMs: Long,
        live: Boolean,
        buffering: Boolean,
        positionMs: Long,
        bufferedMs: Long,
        bytesLoaded: Long,
        idleMs: Long = VOD_IDLE_MS,
    ): StallDecision {
        if (!buffering) {
            return StallDecision(state = StallWatch(), clearStall = prev.stallShown)
        }
        val since = prev.sinceMs
        if (since == null) {
            return StallDecision(
                state =
                    StallWatch(
                        sinceMs = nowMs,
                        lastProgressMs = nowMs,
                        lastBufferedMs = bufferedMs,
                        lastBytesLoaded = bytesLoaded,
                        lastPositionMs = positionMs,
                    ),
            )
        }
        if (live) {
            val held = (nowMs - since).coerceAtLeast(0L)
            val fault = held >= LIVE_FAULT_MS
            val showStall = !fault && !prev.stallShown && held >= LIVE_STALL_MS
            val reportStall = fault
            val next = if (fault) StallWatch() else prev.copy(stallShown = prev.stallShown || showStall)
            return StallDecision(state = next, showStall = showStall, reportStall = reportStall, fault = fault)
        }
        if (abs(positionMs - prev.lastPositionMs) >= SEEK_JUMP_MS) {
            return StallDecision(
                state =
                    StallWatch(
                        sinceMs = nowMs,
                        lastProgressMs = nowMs,
                        lastBufferedMs = bufferedMs,
                        lastBytesLoaded = bytesLoaded,
                        lastPositionMs = positionMs,
                    ),
                clearStall = prev.stallShown,
            )
        }
        val progressed = bufferedMs > prev.lastBufferedMs || bytesLoaded > prev.lastBytesLoaded
        val lastProgress = if (progressed) nowMs else (prev.lastProgressMs ?: since)
        val held = (nowMs - since).coerceAtLeast(0L)
        val idle = (nowMs - lastProgress).coerceAtLeast(0L)
        val fault = idle >= idleMs || held >= VOD_MAX_BUFFER_MS
        val showStall = !fault && !prev.stallShown && held >= VOD_STALL_MS
        val reportStall = !prev.stallReported && held >= VOD_IDLE_MS
        val next =
            if (fault) {
                StallWatch()
            } else {
                prev.copy(
                    lastProgressMs = lastProgress,
                    lastBufferedMs = bufferedMs,
                    lastBytesLoaded = bytesLoaded,
                    stallShown = prev.stallShown || showStall,
                    stallReported = prev.stallReported || reportStall,
                )
            }
        return StallDecision(state = next, showStall = showStall, reportStall = reportStall, fault = fault)
    }

    /**
     * A live stream that reaches STATE_ENDED while opening or playing and meant to play is a fault (the provider closed
     * the connection; a live channel never ends). Films, episodes, recordings, catch-up / "from kick-off" windows, a
     * paused player, another target's stream, an ENDED during a channel change, renew, skip, release, backoff or in-flight
     * /play (conn != HELD or target not held), a sleep stop, and leaving Live TV are left alone.
     */
    fun shouldRecoverLiveEnded(
        isLive: Boolean,
        isActiveState: Boolean,
        holdsTarget: Boolean,
        isRecoveryTarget: Boolean,
        playWhenReady: Boolean,
        ended: Boolean,
        phase: Phase,
        conn: Conn,
        sleepHeld: Boolean,
        hasOwner: Boolean,
    ): Boolean =
        isLive &&
            isActiveState &&
            holdsTarget &&
            isRecoveryTarget &&
            playWhenReady &&
            ended &&
            (phase == Phase.PLAYING || phase == Phase.STALLED || phase == Phase.RECONNECTING || phase == Phase.SWITCHED) &&
            conn == Conn.HELD &&
            !sleepHeld &&
            hasOwner
}
