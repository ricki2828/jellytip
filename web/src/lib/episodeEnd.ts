// The end of an episode on an upright phone: the next one appears under the picture (card b_4b9ef090a063). Pure; tested in
// test/episodeEnd.test.ts. The countdown is made of playback, not of clock time: pausing, buffering, an open menu or a dark screen
// hold it, and a jump inside the credits starts it again.
import { CREDITS_PLAYED_FRAC } from "./iptvNext.ts";
import type { SkipSeg } from "./skipParts.ts";

/** Seconds of credits that play before the next episode starts by itself. */
export const COUNT_SEC = 8;
/** More than this between two readings is a jump, not playback (timeupdate comes about four times a second, also at double speed). */
const JUMP_SEC = 2;

/** The closing credits: a credits part that starts late enough to be the end of the episode, not a wrong mark in the middle. */
export const endCredits = (skips: readonly SkipSeg[], duration: number): SkipSeg | null => (duration > 0 ? skips.find((s) => s.kind === "credits" && s.s >= duration * CREDITS_PLAYED_FRAC) ?? null : null);

export function inEndCredits(skips: readonly SkipSeg[], pos: number, duration: number): boolean {
  const c = endCredits(skips, duration);
  return !!c && pos >= c.s && pos < c.e;
}

export interface Count {
  /** The position at the last reading. */
  at: number;
  /** Seconds of playback left. */
  left: number;
}

export const startCount = (pos: number): Count => ({ at: pos, left: COUNT_SEC });

export function tickCount(c: Count, pos: number, held: boolean): Count {
  const d = pos - c.at;
  if (d < 0 || d > JUMP_SEC) return startCount(pos);
  return { at: pos, left: held ? c.left : Math.max(0, c.left - d) };
}

export interface EndState {
  /** Phone, held upright. */
  upright: boolean;
  /** A personal channel or a double feature: their own rules, as today. */
  chained: boolean;
  hasNext: boolean;
  credits: boolean;
  /** This episode's closing credits are marked: the card waits for them, so it never comes up over the last scene. */
  marked: boolean;
  /** The last seconds of the file. */
  nearEnd: boolean;
  /** Played out, and the next one waits for a press. */
  waiting: boolean;
  /** "Stay on credits" was pressed for this episode. */
  stayed: boolean;
}

export const showEndCard = (s: EndState): boolean => s.upright && !s.chained && s.hasNext && !s.stayed && (s.credits || s.waiting || (s.nearEnd && !s.marked));

/** It counts down only in real credits and only to a library episode: an internet TV stream never opens without a press. */
export const countsDown = (s: EndState, nextIsLibrary: boolean): boolean => showEndCard(s) && s.credits && nextIsLibrary;
