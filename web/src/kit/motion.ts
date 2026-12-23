// jtkit motion: the generated tokens, plus one wrapper over Web Animations that obeys reduced motion.
import { prefersReducedMotion } from "../lib/sheetPhysics.ts";
import { JT_DURATIONS, JT_EASINGS, JT_REDUCED, type JtDuration, type JtEasing } from "./tokens.gen.ts";

export { JT_DURATIONS, JT_EASINGS, JT_RADII, JT_REDUCED, type JtDuration, type JtEasing } from "./tokens.gen.ts";
export { prefersReducedMotion };

type Frames = Keyframe[] | PropertyIndexedKeyframes;

/** Draw a stroked part on (0 to 1) or off (1 to 0). In a part with several contours they all start together. */
export function jtTrim(from: number, to: number): Keyframe[] {
  // The gap is 2, not 1, so no round cap shows as a dot at the far end while the part is fully hidden
  return [from, to].map((t) => ({ strokeDasharray: "1 2", strokeDashoffset: 1 - t }));
}

/** What is left under reduced motion: the first and last opacity, or null when the frames never change it. */
export function reducedFrames(frames: Frames): Keyframe[] | null {
  let first: unknown;
  let last: unknown;
  if (Array.isArray(frames)) {
    first = frames.length > 1 ? frames[0].opacity : undefined; // a lone frame is where it ends, not where it starts
    last = frames.at(-1)?.opacity;
  } else {
    const all = [frames.opacity].flat();
    first = all.length > 1 ? all[0] : undefined;
    last = all.at(-1);
  }
  const out: Keyframe[] = [];
  if (first != null) out.push({ opacity: first as number, offset: 0 });
  if (last != null) out.push({ opacity: last as number, offset: 1 });
  if (out.length === 0 || String(first) === String(last)) return null;
  return out;
}

/**
 * Play `frames` once over a duration token (or, for a move with timings of its own, a number of ms). Put the element in its settled state first (class, attribute, React state),
 * then animate towards it: nothing is held afterwards, so an interrupted or skipped animation still lands right.
 * Reduced motion keeps only the opacity change, at 120 ms; with none, nothing plays and the result is null.
 */
export function jtAnimate(
  el: Element,
  frames: Frames,
  duration: JtDuration | number,
  easing: JtEasing | "linear" = "cinema",
): Animation | null {
  if (typeof el.animate !== "function") return null;
  if (!prefersReducedMotion()) {
    return el.animate(frames, {
      duration: typeof duration === "number" ? duration : JT_DURATIONS[duration],
      easing: easing === "linear" ? easing : JT_EASINGS[easing],
    });
  }
  const reduced = reducedFrames(frames);
  return reduced && el.animate(reduced, { duration: JT_REDUCED.opacity, easing: "linear" });
}
