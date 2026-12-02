// Words for a failed load (pure; tested in web/test/loadError.test.ts). Plain sentences only: never a status code, an
// exception text or "Failed to fetch".

/** What went wrong, in one plain sentence. 0 = unreachable. */
export function failureMessage(status: number): string {
  if (status === 0) return "The server can't be reached.";
  if (status === 429) return "The server asked us to slow down.";
  if (status === 401 || status === 403) return "The server didn't accept that. Signing in again may help.";
  if (status >= 500) return "The server is busy.";
  return "Something went wrong.";
}

/** The status carried by an exception from the Jellyfin client (HttpError.status), else 0 (a network failure). */
export function statusOf(e: unknown): number {
  const s = e && typeof e === "object" ? (e as { status?: unknown }).status : undefined;
  return typeof s === "number" && isFinite(s) ? s : 0;
}

/** Whole seconds until the scheduled retry (at least 1 while it is still ahead), or null when none is scheduled. */
export function secondsUntil(retryAt: number | null | undefined, now: number): number | null {
  if (retryAt == null) return null;
  return Math.max(1, Math.ceil((retryAt - now) / 1000));
}

/** The quiet "trying again" line; null when no retry is scheduled. */
export function retryLine(seconds: number | null): string | null {
  if (seconds == null) return null;
  if (seconds >= 120) return `Trying again in ${Math.round(seconds / 60)} min...`;
  return `Trying again in ${seconds} s...`;
}

/** Plain words for a thrown error: an HTTP status says what the server did; a failed fetch (TypeError) is "can't be reached";
 *  anything our own code threw is a generic sentence, never "can't be reached". */
export function describeError(e: unknown): string {
  const s = e && typeof e === "object" ? (e as { status?: unknown }).status : undefined;
  if (typeof s === "number" && isFinite(s)) return failureMessage(s);
  if (e instanceof TypeError) return failureMessage(0);
  return "Something went wrong.";
}
