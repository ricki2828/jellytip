// Home hero trailer rules (TV port: JellytipHeroRest.kt, owner's 2-Dec decision; commits 2bcf00d7, d76f8cca, 7c6fa66b). The hero's
// trailer plays MUTED once Home has rested (no input for REST_MS), starts past the studio logo, and holds the carousel's rotation
// for TRAILER_HOLD_MS while it plays. Pure helpers, tested in web/test/heroRest.test.ts. Times are epoch ms (Date.now()).

/** Rotation holds this long from the trailer's start (then turns as before). */
export const TRAILER_HOLD_MS = 20_000;
/** Where a hero trailer starts: past the studio ident (a fixed offset; there is no per-trailer marker). */
export const TRAILER_SKIP_START_MS = 6_000;
/** A trailer shorter than this is played from the start (the offset would eat most of it). */
export const TRAILER_SKIP_MIN_DURATION_MS = 30_000;
/** After this many at-rest trailers in a row with no input, autoplay stops until the next input (idle Home all night). */
export const MAX_REST_TRAILERS = 3;
/** No input for this long = Home is at rest (TV HOME_TRAILER_DELAY_MS; web's existing trailer delay). */
export const REST_MS = 2_500;

/** May another at-rest trailer start: the cap is not reached and no screensaver / idle overlay is up (web has none: always false). */
export const mayAutoplay = (restTrailersSoFar: number, screensaverUp = false): boolean => !screensaverUp && restTrailersSoFar < MAX_REST_TRAILERS;

/** How much longer Home must stay quiet before it counts as at rest (0 = at rest now). */
export const restRemainingMs = (now: number, lastInput: number, restMs: number = REST_MS): number => Math.min(restMs, Math.max(0, lastInput + restMs - now));

/** Where to seek once the trailer's duration is known: 6 s, 0 for short or unknown durations (never more than a quarter of it). */
export const startOffsetMs = (durationMs: number): number =>
  !isFinite(durationMs) || durationMs < TRAILER_SKIP_MIN_DURATION_MS ? 0 : Math.min(TRAILER_SKIP_START_MS, durationMs / 4);

/** How much longer the carousel holds for a hero trailer that started at `startedAt`; 0 when none plays for this slide. */
export const holdLeftMs = (playingForThisSlide: boolean, startedAt: number, now: number): number =>
  playingForThisSlide ? Math.min(TRAILER_HOLD_MS, Math.max(0, startedAt + TRAILER_HOLD_MS - now)) : 0;

/**
 * One-connection rule: a hero trailer is a library (Jellyfin) clip or a YouTube one. Anything that looks like a companion IPTV
 * route is never autoplayed, so a hero can never open an IPTV provider stream.
 */
export const trailerUrlAllowed = (url: string): boolean => !url.includes("/v1/iptv/") && !url.includes("/iptv/play");

/**
 * The at-rest / rotating hero trailer is allowed only for a library clip: its address starts with the Jellyfin base. (trailerUrlAllowed
 * stays as an extra guard.) A companion, provider or absolute address never autoplays from the hero's rest path.
 */
export const libraryTrailerUrl = (url: string, jfBase: string): boolean => url.startsWith(`${jfBase}/`) && trailerUrlAllowed(url);

/** Slack added to the clip's remaining length for the sound-on hold's backstop. */
export const SOUND_HOLD_SLACK_MS = 10_000;
/** The backstop when the clip's length is unknown. */
export const SOUND_HOLD_UNKNOWN_MS = 60_000;
/** A video that stalls (waiting / stalled, no progress) this long lets the carousel go on. */
export const STALL_RELEASE_MS = 10_000;

/** When a sound-on hold gives up: the clip's remaining length (past the start offset) plus slack; 60 s when the length is unknown. */
export const soundHoldDeadline = (startedAt: number, durationMs: number, offsetMs: number): number =>
  startedAt + (isFinite(durationMs) && durationMs > 0 ? Math.max(0, durationMs - offsetMs) + SOUND_HOLD_SLACK_MS : SOUND_HOLD_UNKNOWN_MS);

/** How much longer the carousel holds for the playing trailer: 20 s from its start, or until the backstop when it has sound. */
export const holdLeftFor = (p: { startedAt: number; sound: boolean; deadline: number }, now: number): number =>
  p.sound ? Math.max(0, p.deadline - now) : holdLeftMs(true, p.startedAt, now);
