package com.github.damontecres.wholphin.jellytip.home

import android.os.SystemClock

/**
 * Home "at rest" and the hero trailer rules of the owner's 2-Dec decision: the hero's trailer plays MUTED once Home has
 * rested (no key press for [JellytipHomeTokens.HOME_TRAILER_DELAY_MS], the existing rest delay), starts past the studio logo,
 * and holds the carousel's rotation for [TRAILER_HOLD_MS] while it plays. Pure helpers are unit tested.
 */
object JellytipHeroRest {
    /** Rotation holds this long from the trailer's start (then turns as before). */
    const val TRAILER_HOLD_MS = 20_000L

    /** Where a hero trailer starts: past the studio ident (a fixed offset; there is no per-trailer marker). */
    const val TRAILER_SKIP_START_MS = 6_000L

    /** A trailer shorter than this is played from the start (the offset would eat most of it). */
    const val TRAILER_SKIP_MIN_DURATION_MS = 30_000L

    /** Largest `trailerStartMs` accepted from the companion. */
    const val TRAILER_START_MAX_MS = 60_000L

    /** A preview never starts inside the clip's last 10 s. */
    const val TRAILER_START_TAIL_MS = 10_000L

    /** How long an autoplayed trailer waits for the companion's start before it uses the fixed skip. */
    const val TRAILER_START_WAIT_MS = 1_500L

    /** After this many at-rest trailers in a row with no key press, autoplay stops until the next key press (idle Home all night). */
    const val MAX_REST_TRAILERS = 3

    @Volatile
    var lastKeyAt = 0L
        private set

    /** At-rest trailers started since the last key press. */
    @Volatile
    var restTrailers = 0
        private set

    /** Any key press on Home (called from the page's key preview; never consumes). */
    fun touch(now: Long = SystemClock.uptimeMillis()) {
        lastKeyAt = now
        restTrailers = 0
    }

    /** Record an at-rest (autoplayed) trailer start. */
    fun noteRestTrailer() {
        restTrailers++
    }

    /** May another at-rest trailer start: the cap is not reached and no screensaver is up. */
    fun mayAutoplay(
        restTrailersSoFar: Int,
        screensaverUp: Boolean,
    ): Boolean = !screensaverUp && restTrailersSoFar < MAX_REST_TRAILERS

    /** How much longer Home must stay quiet before it counts as at rest (0 = at rest now). */
    fun restRemainingMs(
        now: Long,
        lastKey: Long,
        restMs: Long,
    ): Long = (lastKey + restMs - now).coerceIn(0L, restMs)

    /** Where to seek once the trailer's duration is known: [TRAILER_SKIP_START_MS], 0 for short or unknown durations. */
    fun startOffsetMs(durationMs: Long): Long =
        if (durationMs < TRAILER_SKIP_MIN_DURATION_MS) 0L else minOf(TRAILER_SKIP_START_MS, durationMs / 4)

    /** A companion `trailerStartMs`: 0-60 s, anything else = not known. */
    fun knownStartMs(value: Long?): Long? = value?.takeIf { it in 0L..TRAILER_START_MAX_MS }

    /** Where to OPEN the clip (before the first picture): the known start of an autoplayed trailer; 0 for an explicit play or when not known. */
    fun openAtMs(
        autoplay: Boolean,
        knownMs: Long?,
    ): Long = if (autoplay) knownStartMs(knownMs) ?: 0L else 0L

    /**
     * Where an autoplayed trailer ends, or null for its own end: the companion's [endMs], only when at least 10 s play before it.
     * An explicit play always runs to the end.
     */
    fun endAtMs(
        autoplay: Boolean,
        knownMs: Long?,
        endMs: Long?,
    ): Long? = endMs?.takeIf { autoplay && it >= (knownStartMs(knownMs) ?: 0L) + TRAILER_START_TAIL_MS }

    /**
     * Where to seek once the duration is known, or null to stay: an autoplayed trailer without a known start takes the fixed skip
     * ([startOffsetMs]); a known start inside the last 10 s (another file than the one analysed) goes back to the top. An explicit
     * play never moves.
     */
    fun correctionMs(
        autoplay: Boolean,
        knownMs: Long?,
        durationMs: Long,
    ): Long? {
        if (!autoplay) return null
        val known = knownStartMs(knownMs) ?: return startOffsetMs(durationMs).takeIf { it > 0L }
        return if (durationMs > 0L && known > durationMs - TRAILER_START_TAIL_MS) 0L else null
    }

    /** How much longer the carousel holds for a hero trailer that started at [startedAt]; 0 when none plays for this slide. */
    fun holdLeftMs(
        playingForThisSlide: Boolean,
        startedAt: Long,
        now: Long,
    ): Long = if (!playingForThisSlide) 0L else (startedAt + TRAILER_HOLD_MS - now).coerceIn(0L, TRAILER_HOLD_MS)

    /**
     * One-connection rule: a hero trailer is a library (Jellyfin) clip. Anything that looks like a companion IPTV route is
     * never autoplayed, so a hero can never open an IPTV provider stream.
     */
    fun trailerUrlAllowed(url: String): Boolean = !url.contains("/v1/iptv/") && !url.contains("/iptv/play")
}
