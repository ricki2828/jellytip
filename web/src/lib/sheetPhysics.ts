// Stage 4: CinemaSheet swipe physics. Pure math (no DOM) so the drag loop can write one transform per frame with zero React renders.
export const SHEET_IN_MS = 320;
export const SHEET_OUT_MS = 220;
/** Upward pull never travels past this many px (rubber band). */
export const SHEET_MAX_PULL = 36;
/** Fraction of the sheet height that dismisses on release regardless of speed. */
export const SHEET_DISMISS_FRACTION = 0.35;
/** px/ms downward that counts as a flick, once the sheet has moved at least SHEET_FLICK_MIN_DY. */
export const SHEET_FLICK_VELOCITY = 0.5;
export const SHEET_FLICK_MIN_DY = 24;

/** Finger delta -> sheet offset: 1:1 downward, asymptotic rubber band upward. */
export function dragOffset(dy: number, maxPull = SHEET_MAX_PULL): number {
  if (!Number.isFinite(dy)) return 0;
  if (dy >= 0) return dy;
  const up = -dy;
  return -(maxPull * up) / (up + maxPull);
}

export interface DragSample {
  y: number;
  t: number;
}

/** Trailing window used for flick speed: long enough to survive a repeated final coordinate, short enough that a real pause reads as stopped. */
export const VELOCITY_WINDOW_MS = 100;

/** Downward px/ms over the trailing window ending at the newest sample (the release is the newest, so a pause before lifting decays it). */
export function releaseVelocity(samples: readonly DragSample[], windowMs = VELOCITY_WINDOW_MS): number {
  if (samples.length < 2) return 0;
  const last = samples[samples.length - 1];
  let first = last;
  for (let i = samples.length - 2; i >= 0 && last.t - samples[i].t <= windowMs; i--) first = samples[i];
  const dt = last.t - first.t;
  return dt > 0 ? (last.y - first.y) / dt : 0;
}

/** dy = how far the sheet is from rest (distance rule); fingerDy = how far the finger actually travelled (flick minimum; defaults to dy). */
export function shouldDismiss(dy: number, velocity: number, height: number, fingerDy = dy): boolean {
  if (!(dy > 0) || !(height > 0)) return false;
  return dy >= height * SHEET_DISMISS_FRACTION || (velocity >= SHEET_FLICK_VELOCITY && fingerDy >= SHEET_FLICK_MIN_DY);
}

export const prefersReducedMotion = (): boolean => typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches;

/** How long the closing state stays mounted: the exit duration, or nothing under reduced motion. */
export const exitMs = (reduced: boolean): number => (reduced ? 0 : SHEET_OUT_MS);
