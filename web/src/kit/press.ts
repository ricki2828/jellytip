// Moves of a whole element rather than of an icon's coat: the press, the "Get it" badge and a focused row's fill.
// Each plays once, is safe to call again while it runs, and does nothing under reduced motion.
import { JT_DIP, JT_PRESS } from "./dip.gen.ts";
import { JT_MOVES } from "./moves.gen.ts";
import { JT_EASINGS, jtAnimate } from "./motion.ts";
import type { JtEasing } from "./tokens.gen.ts";

const running = new WeakMap<Element, Animation>();

/** `frames` gets the element's computed style when an earlier move is still running on it, else null. */
function replace(el: Element, frames: (now: CSSStyleDeclaration | null) => Keyframe[], ms: number, easing: JtEasing | "linear"): Animation | null {
  const old = running.get(el);
  const next = frames(old?.playState === "running" ? getComputedStyle(el) : null);
  old?.cancel();
  const animation = jtAnimate(el, next, ms, easing);
  if (animation) running.set(el, animation);
  return animation;
}

/**
 * The press: the pressed thing, and only it, dips in size once. A second press starts from the size the first has reached.
 * Uses the CSS `scale` property, so an element's own `transform` is left alone.
 */
export function jtPress(el: Element): Animation | null {
  const { at, scale, ms } = JT_PRESS;
  return replace(
    el,
    (now) => {
      const from = (now && parseFloat(now.scale)) || 1;
      return at.map((offset, i) => ({ offset, scale: String(i === 0 ? from : scale[i]) }));
    },
    ms,
    "linear",
  );
}

/**
 * "Get it" was pressed: its badge goes down once and comes back, while the icon's coat rises (turnOn="get", the same time).
 * A second press starts from where the badge is. Uses the CSS `translate` property.
 */
export function jtBadgeDip(el: Element): Animation | null {
  const { at, y, ms } = JT_MOVES.get;
  return replace(
    el,
    (now) => {
      const from = (now && parseFloat(now.translate.split(" ")[1])) || 0;
      return at.map((offset, i) => ({
        offset,
        translate: `0px ${i === 0 ? from : y[i]}px`,
        easing: i === 0 ? JT_EASINGS.cinema : JT_DIP.setEasing,
      }));
    },
    ms,
    "linear",
  );
}

/**
 * A row has just been given its cream fill: the fill, an element of its own behind the row's content, settles into size. Call
 * it in the same frame as the fill appears. The easing is over the whole time and not between the sizes, as in the drawing the
 * owner picked: the fill is at its largest after about 30 ms and spends the rest settling.
 */
export function jtFocusFill(fill: Element): Animation | null {
  const { at, x, y, ms } = JT_MOVES.fill;
  return replace(fill, () => at.map((offset, i) => ({ offset, scale: `${x[i]} ${y[i]}` })), ms, "cinema");
}
