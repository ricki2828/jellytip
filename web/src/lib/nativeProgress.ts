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

/** Judge one reported position: whether it may be saved, and the guard to carry on with. */
export function resumeGuardStep(g: ResumeGuard, positionMs: number): { save: boolean; guard: ResumeGuard } {
  if (g.reached) return { save: true, guard: g };
  if (positionMs >= g.floorMs) return { save: true, guard: { ...g, reached: true } };
  return { save: false, guard: g };
}
