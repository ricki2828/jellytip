// Where an AUTOPLAYED trailer starts: past rating cards, warnings and studio idents (contract jellytip-trailerstart-20261222).
// The companion's per-trailer offset travels in the preview's own address as a media fragment (`#t=7.5`), which makes the browser
// OPEN there: the first picture drawn is footage, never the card. No offset known: the fixed skip (heroRest.startOffsetMs) as before.
// An explicit play (the Trailer button's modal) uses the plain address, so it always runs from 0:00.
import { startOffsetMs } from "./heroRest.ts";

/** A usable companion answer: a whole number of ms, 0-60 s. Anything else = not known. */
export const trailerStartMs = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) && v >= 0 && v <= 60_000 ? Math.round(v) : null);

/** The preview address for `url` opening at `ms`; unchanged when the start is not known. */
export function withTrailerStart(url: string, ms: number | null | undefined): string {
  const at = trailerStartMs(ms);
  return at === null ? url : `${url.split("#")[0]}#t=${at / 1000}`;
}

/** The start carried by a preview address, in ms; null when it has none. */
export function trailerStartOf(url: string | null | undefined): number | null {
  const m = /#t=(\d+(?:\.\d+)?)$/.exec(url ?? "");
  return m ? trailerStartMs(Number(m[1]) * 1000) : null;
}

/** On loadedmetadata: `offsetMs` = where the preview starts, `seek` = the caller must move there (the browser did not open there by itself). */
export function previewStart(url: string, durationMs: number): { offsetMs: number; seek: boolean } {
  const known = trailerStartOf(url);
  if (known === null) {
    const offsetMs = startOffsetMs(durationMs);
    return { offsetMs, seek: offsetMs > 0 };
  }
  // A start inside the last 10 s (the file is not the one that was analysed): from the top
  if (Number.isFinite(durationMs) && known > durationMs - 10_000) return { offsetMs: 0, seek: true };
  return { offsetMs: known, seek: false };
}
