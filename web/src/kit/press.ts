// The press: the pressed thing, and only it, dips in size once. Safe to call again mid-press.
import { JT_PRESS } from "./dip.gen.ts";
import { jtAnimate } from "./motion.ts";

const running = new WeakMap<Element, Animation>();

/** Uses the CSS `scale` property, so an element's own `transform` is left alone. Nothing plays under reduced motion. */
export function jtPress(el: Element): Animation | null {
  const old = running.get(el);
  // A second press starts from the size the first one has reached
  const from = old?.playState === "running" ? parseFloat(getComputedStyle(el).scale) || 1 : 1;
  old?.cancel();
  const frames = JT_PRESS.at.map((offset, i) => ({ offset, scale: String(i === 0 ? from : JT_PRESS.scale[i]) }));
  const next = jtAnimate(el, frames, JT_PRESS.ms, "linear");
  if (next) running.set(el, next);
  return next;
}
