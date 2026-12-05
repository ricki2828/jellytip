// Saving watch progress from the native (phone) player: two small pure rules, kept out of the component so they can be tested.

/** How far below the resume point a report may be and still count as "the player got there" (seek rounding, a keyframe before it). */
export const RESUME_SLACK_MS = 5000;

/**
 * Resume guard. The native player gives no seek event, so "the person seeked back" cannot be told apart from "the start
 * position was never applied". The safe rule: a session opened with a resume position saves nothing below (resume - slack)
 * until one report has reached it; from then on everything saves normally (a deliberate rewind after that is kept).
 * A from-zero start (lost seek) or an early quit therefore never overwrites the saved position with a lower one.
 */
export interface ResumeGuard {
  floorMs: number;
  reached: boolean;
}

export const newResumeGuard = (resumeMs: number): ResumeGuard => {
  const floorMs = resumeMs > 0 ? Math.max(0, resumeMs - RESUME_SLACK_MS) : 0;
  return { floorMs, reached: floorMs <= 0 };
};

/**
 * Judge one reported position: whether it may be saved, and the guard to carry on with. A resume point beyond the file's real
 * length (a different provider file) can never be reached, so a position within the slack of a known duration also counts as
 * reached. `ended` (played to the end) is never blocked.
 */
export function resumeGuardStep(g: ResumeGuard, positionMs: number, durationMs = 0, ended = false): { save: boolean; guard: ResumeGuard } {
  if (g.reached) return { save: true, guard: g };
  if (ended || positionMs >= g.floorMs || (durationMs > 0 && positionMs >= durationMs - RESUME_SLACK_MS)) return { save: true, guard: { ...g, reached: true } };
  return { save: false, guard: g };
}

export interface Timers {
  set(fn: () => void, ms: number): unknown;
  clear(h: unknown): void;
}

/**
 * Last value wins. While the phone's WebView is paused the native progress events queue and arrive together on return;
 * saving each one fires a burst of near-simultaneous POSTs whose arrival order is not guaranteed, so an older, lower
 * position could land last. Events inside one `delayMs` window collapse into the latest one.
 */
export function makeCoalescer<T>(sink: (v: T) => void, delayMs: number, timers: Timers = { set: (f, ms) => setTimeout(f, ms), clear: (h) => clearTimeout(h as ReturnType<typeof setTimeout>) }) {
  let pending: { v: T } | null = null;
  let handle: unknown = null;
  const clearTimer = () => {
    if (handle !== null) timers.clear(handle);
    handle = null;
  };
  const flush = () => {
    clearTimer();
    const p = pending;
    pending = null;
    if (p) sink(p.v);
  };
  return {
    push(v: T) {
      pending = { v };
      if (handle === null) handle = timers.set(flush, delayMs);
    },
    flush,
    /** Drop what is waiting (a newer, final value is about to be sent instead). */
    cancel() {
      clearTimer();
      pending = null;
    },
  };
}
