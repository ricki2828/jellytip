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
