// Where an AUTOPLAYED trailer starts: past rating cards, warnings and studio idents (contract jellytip-trailerstart-20261222).
// The companion's per-trailer offset travels in the preview's own address as a media fragment (`#t=7.5`), which makes the browser
// OPEN there: the first picture drawn is footage, never the card. No offset known: the fixed skip (heroRest.startOffsetMs) as before.
// An explicit play (the Trailer button's modal) uses the plain address, so it always runs from 0:00.
import { startOffsetMs } from "./heroRest.ts";

/** A usable companion answer: a whole number of ms, 0-60 s. Anything else = not known. */
export const trailerStartMs = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) && v >= 0 && v <= 60_000 ? Math.round(v) : null);

/** Where the end cards begin ("Subscribe", date, logos), in ms; anything unusable = plays to its own end. */
export const trailerEndMs = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) && v > 0 ? Math.round(v) : null);

/** Least footage a trimmed preview must still show. */
const MIN_PLAY_MS = 10_000;

/** The preview address for `url` opening at `ms` and ending at `endMs`; unchanged when neither is known. `end` is our own key
 *  (browsers skip it): the player stops there through the same path as a normal end. */
export function withTrailerStart(url: string, ms: number | null | undefined, endMs?: number | null): string {
  const at = trailerStartMs(ms);
  const end = trailerEndMs(endMs);
  const parts = [at === null ? "" : `t=${at / 1000}`, end === null || end < (at ?? 0) + MIN_PLAY_MS ? "" : `end=${end / 1000}`].filter(Boolean);
  return parts.length ? `${url.split("#")[0]}#${parts.join("&")}` : url;
}

/** The end carried by a preview address, in ms; null = its own end. */
export function trailerEndOf(url: string | null | undefined): number | null {
  const m = /[#&]end=(\d+(?:\.\d+)?)$/.exec(url ?? "");
  return m ? trailerEndMs(Number(m[1]) * 1000) : null;
}

/** On timeupdate: the preview at `url` has reached its end cards. */
export function atTrailerEnd(url: string, currentSec: number): boolean {
  const end = trailerEndOf(url);
  return end !== null && currentSec * 1000 >= end;
}

/** The start carried by a preview address, in ms; null when it has none. */
export function trailerStartOf(url: string | null | undefined): number | null {
  const m = /#t=(\d+(?:\.\d+)?)(?:&|$)/.exec(url ?? "");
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
