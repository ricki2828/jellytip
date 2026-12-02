// Shared retry rules (pure; tested in web/test/retry.test.ts). Product rule: only a 404 means "missing"; every other
// failure retries with backoff (5 s doubling to 5 min) while the screen is mounted and is never cached.

export const RETRY_MIN_MS = 5_000;
export const RETRY_MAX_MS = 5 * 60_000;

/** Wait before retry number `failures` (1 = first failure): 5 s, 10 s, 20 s ... capped at 5 min. */
export const backoffMs = (failures: number): number => Math.min(RETRY_MAX_MS, RETRY_MIN_MS * 2 ** Math.max(0, Math.min(failures, 30) - 1));

/** What an HTTP status means for a per-user "does this server have it" question. */
export type StatusClass = "ok" | "missing" | "retry";
export function classifyStatus(status: number): StatusClass {
  if (status >= 200 && status < 300) return "ok";
  if (status === 404 || status === 501) return "missing"; // the route is not on this server: final
  return "retry"; // 0 (unreachable), 401, 5xx, 429 ...: not an answer
}

// ---------- IPTV stream route: "the server is still closing the previous stream" ----------

/** Waits (ms) before each retry of a first play answered 503 busy_closing: 1 s, 2 s, 4 s, then give up. */
export const BUSY_CLOSING_DELAYS_MS: readonly number[] = [1000, 2000, 4000];

/** True for the stream route's `busy_closing` answer (status 503, body {error: "busy_closing"} or a text mentioning it). */
export function isBusyClosing(status: number, body: unknown): boolean {
  if (status !== 503) return false;
  if (typeof body === "string") return body.includes("busy_closing");
  if (body && typeof body === "object") {
    const o = body as { error?: unknown; code?: unknown; reason?: unknown };
    return [o.error, o.code, o.reason].some((v) => v === "busy_closing");
  }
  return false;
}

/** Delay before busy_closing retry number `attempt` (0-based), or null when the retries are used up. */
export function busyClosingDelay(attempt: number): number | null {
  return attempt >= 0 && attempt < BUSY_CLOSING_DELAYS_MS.length ? BUSY_CLOSING_DELAYS_MS[attempt] : null;
}

// ---------- last known playback position ----------

/**
 * Position to report when the player stops. The live element is the truth while it is still there; when React has
 * already detached it (browser Back, route change) the last timeupdate value stands. Zero is only reported when
 * playback truly was at 0 (a missing element AND nothing ever seen reports null: "unknown", not 0).
 */
export function stopPositionSec(live: number | null | undefined, last: number | null | undefined): number | null {
  if (typeof live === "number" && isFinite(live) && live > 0) return live;
  if (typeof last === "number" && isFinite(last) && last > 0) return last;
  if (typeof live === "number" && isFinite(live)) return live; // element present and genuinely at 0
  if (typeof last === "number" && isFinite(last)) return last;
  return null;
}
