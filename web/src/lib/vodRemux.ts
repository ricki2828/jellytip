// IPTV VOD played through the server's compat remux (AC-3/DTS films → fMP4 + AAC): the stream is not byte-range seekable and
// begins at `startAt`, so the element's currentTime is relative to that. These pure helpers map between the two clocks.

export interface RemuxAnswer { remux?: boolean; startAt?: number; duration?: number | null }

/** Seconds into the title the stream began (0 when the answer isn't a remux). */
export const remuxOffset = (a: RemuxAnswer | null | undefined): number => (a?.remux ? Math.max(0, Math.floor(a.startAt ?? 0)) : 0);

/** The browser's own words for a refused file, for the debug log only: short, and never a link (it can carry a stream token). */
export const mediaErrorText = (message: string | null | undefined): string | null =>
  (message ?? "").replace(/\S*(?:\/\/|\/s\/)\S*/g, "<link>").trim().slice(0, 160) || null;

/** A film or episode that connected but never played on this device. */
export interface RefusedFile {
  /** A film or episode from the provider (not live, catch-up or a recording). */
  title: boolean;
  /** The answer that failed was already the server's repackaged stream. */
  remux: boolean;
  /** Repackaging was asked for once already on this title. */
  asked: boolean;
  /** This title's file has shown a picture here, now or before a reopen. */
  played: boolean;
  /** The answer's file type: an MP4 is already what repackaging would give. */
  mime: string | null | undefined;
  /** What the stream link answers now, and the element's MediaError code. */
  status: number;
  mediaError: number | null | undefined;
}

/**
 * Ask the server once to repackage the file (`remux=1`, as the TV app does)? Only when the browser refused the file itself: the link
 * works and the error is 4, "source not supported" (26-Dec: an MKV with plain H.264 + AAC, refused five times in a row). The picture
 * is copied, so this can't help a picture format the browser can't decode. The link's own check (HEAD) says 200 without asking the
 * provider, so a reopen the provider turned down also reads as error 4: a file that has played, or an MP4, is left to recovery.
 */
export const wantsRepackage = (f: RefusedFile): boolean =>
  f.title && !f.remux && !f.asked && !f.played && !!f.mime && !/mp4/i.test(f.mime) && f.status >= 200 && f.status < 300 && f.mediaError === 4;

/** Element time → position in the title. */
export const toTimeline = (elementTime: number, offset: number): number => Math.max(0, elementTime) + offset;

export type SeekPlan = { kind: "local"; t: number } | { kind: "reload"; start: number };

/**
 * Where a seek (to a title position) is served: inside what the element has buffered it's a plain currentTime move (element
 * time = target - offset); anywhere else the stream is reloaded to begin at the target (start=<sec>). [length] clamps to the
 * title (0 = unknown: only the lower bound).
 */
export function planSeek(to: number, offset: number, buffered: ReadonlyArray<readonly [number, number]>, length = 0): SeekPlan {
  const max = length > 0 ? Math.max(0, length - 1) : Infinity;
  const target = Math.floor(Math.min(Math.max(0, to), max));
  const el = target - offset;
  if (el >= 0 && buffered.some(([s, e]) => el >= s && el <= e - 1)) return { kind: "local", t: el };
  return { kind: "reload", start: target };
}

/** TimeRanges → plain pairs. */
export function rangesOf(r: { length: number; start(i: number): number; end(i: number): number }): Array<[number, number]> {
  const out: Array<[number, number]> = [];
  for (let i = 0; i < r.length; i++) out.push([r.start(i), r.end(i)]);
  return out;
}

/** A held title position (taken when a stream was released) and the provider length it was taken against. */
export interface HeldPos { pos: number; dur: number }

/**
 * The position a report may use. A released stream's clock restarts from 0 (a converted one reads its base offset), so while a
 * hold exists a report never goes below it: max(held, live).
 */
export function reportPoint(live: HeldPos, held: HeldPos | null): HeldPos {
  if (!held) return live;
  return live.pos >= held.pos ? live : { pos: held.pos, dur: held.dur > 0 ? held.dur : live.dur };
}

/** Taking a new hold keeps the larger: a reopen that never played (clock 0 / its base) must not lower a good one. */
export const keepHold = (old: HeldPos | null, next: HeldPos): HeldPos => (old && old.pos > next.pos ? old : next);

/** The hold ends only once the real position has got back to it (5 s of slack), not on any tick of a fresh clock. */
export const HOLD_SLACK_S = 5;
export const heldAfterTick = (held: HeldPos | null, livePos: number): HeldPos | null => (held && livePos >= held.pos - HOLD_SLACK_S ? null : held);

/** Where a reopen starts: the held position when it is past the first 5 s, else what was asked for (resume point or 0). */
export const resumeFrom = (held: HeldPos | null, asked: number): number => (held && held.pos > 5 ? Math.floor(held.pos) : asked);

/** What to save as watch progress: the title position and the provider length (the element's duration is the fragment, not the film). */
export function progressFor(elementTime: number, offset: number, elementDuration: number, length: number, remux: boolean): { pos: number; dur: number } {
  const pos = remux ? toTimeline(elementTime, offset) : elementTime;
  const ed = isFinite(elementDuration) && elementDuration > 0 ? elementDuration : 0;
  return { pos, dur: remux ? length : ed || length };
}
