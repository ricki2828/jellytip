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

/** Downward px/ms from the two newest samples (0 when there is not enough to tell). */
export function releaseVelocity(samples: readonly DragSample[]): number {
  if (samples.length < 2) return 0;
  const a = samples[samples.length - 2];
  const b = samples[samples.length - 1];
  const dt = b.t - a.t;
  return dt > 0 ? (b.y - a.y) / dt : 0;
}

export function shouldDismiss(dy: number, velocity: number, height: number): boolean {
  if (!(dy > 0) || !(height > 0)) return false;
  return dy >= height * SHEET_DISMISS_FRACTION || (velocity >= SHEET_FLICK_VELOCITY && dy >= SHEET_FLICK_MIN_DY);
}

export const prefersReducedMotion = (): boolean => typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches;

/** How long the closing state stays mounted: the exit duration, or nothing under reduced motion. */
export const exitMs = (reduced: boolean): number => (reduced ? 0 : SHEET_OUT_MS);
