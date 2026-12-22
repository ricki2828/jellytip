// The dip (direction A, provisional): the coat's wave rises or falls inside the icon's outline. No React here.
// At rest an icon is its static drawing; the wave exists only while it moves, and stops exactly where the drawing has it.
import { JT_DIP, JT_DIP_FORMS, type JtDipForm } from "./dip.gen.ts";
import { JT_EASINGS, jtAnimate, prefersReducedMotion } from "./motion.ts";

export interface DipChange {
  /** The drawing itself was swapped (add to check, play to pause). */
  iconChanged: boolean;
  on: boolean;
  /** Turning off is instant: another item took over (tabs, the rail). */
  offAtOnce: boolean;
}

export type DipMove = { kind: "none" } | { kind: "fade" } | { kind: "wave"; from: number; over: number; end: number; ms: number };

export function dipForm(name: string, small: boolean): JtDipForm | undefined {
  return (small ? JT_DIP_FORMS[`${name}.sm`] : undefined) ?? JT_DIP_FORMS[name];
}

/** What a change plays. `y` is where the wave is now, moving or not: an interrupted move carries on from there. */
export function planDip(form: JtDipForm, { iconChanged, on, offAtOnce }: DipChange, y: number, reduced: boolean): DipMove {
  if (!on && offAtOnce) return { kind: "none" };
  if (reduced) return { kind: on && !iconChanged ? "fade" : "none" };
  const end = on ? form.dip : form.rest;
  return {
    kind: "wave",
    from: iconChanged ? JT_DIP.empty : y,
    over: end + (on || iconChanged ? -JT_DIP.overshoot : JT_DIP.overshoot), // past the line in the direction of travel
    end,
    ms: iconChanged ? (on ? JT_DIP.arriveMs : JT_DIP.surgeMs) : JT_DIP.dipMs,
  };
}

export interface DipRun {
  /** Where the wave is this instant, or null when this run has no wave. */
  y(): number | null;
  /** Drop the move and show the static drawing. */
  stop(): void;
}

type Styled = Element & ElementCSSInlineStyle;

const at = (form: JtDipForm, y: number) => `translate(${form.phase}px, ${y}px)`;

/**
 * Play `move` on an icon already rendered in its new state. `svg` holds the parts and, beneath them, `.jt-dip` (the
 * clipped group, hidden by its display attribute) around `.jt-dip-wave`. Inline styles are set for the length of the move only.
 */
export function playDip(svg: Element, form: JtDipForm, move: DipMove, done: () => void): DipRun | null {
  if (move.kind === "none") return null;
  const one = (selector: string) => svg.querySelector<Styled>(selector);
  const coat = one(".jt-p-coat");
  const rest = one(".jt-p-coatrest");
  const layer = one(".jt-dip");
  const wave = one(".jt-dip-wave");
  if (!coat || !rest || !layer || !wave) return null;

  const fade = move.kind === "fade";
  const animation = fade
    ? jtAnimate(coat, [{ opacity: 0 }, { opacity: 1 }], "micro", "linear")
    : jtAnimate(
        wave,
        [
          { transform: at(form, move.from), easing: JT_EASINGS.cinema },
          { transform: at(form, move.over), offset: JT_DIP.split, easing: JT_DIP.setEasing },
          { transform: at(form, move.end) },
        ],
        move.ms,
        "linear",
      );
  if (!animation) return null;

  if (fade) {
    rest.style.opacity = "1"; // stays under the coat until the coat is solid
  } else {
    layer.style.display = "inline";
    wave.style.transform = at(form, move.end);
    coat.style.opacity = rest.style.opacity = "0";
  }
  const stop = () => {
    animation.onfinish = null;
    animation.cancel();
    layer.style.display = wave.style.transform = coat.style.opacity = rest.style.opacity = "";
  };
  animation.onfinish = () => {
    stop();
    done();
  };
  return { y: () => (fade ? null : new DOMMatrixReadOnly(getComputedStyle(wave).transform).m42), stop };
}

/** One icon's dips, one at a time and never queued. JtDipIcon owns one per instance. */
export function createDip() {
  let run: DipRun | null = null;
  return {
    /** `before` is the form and state shown until now: where the coat stands when nothing is moving. */
    change(svg: Element, form: JtDipForm, change: DipChange, before: { form: JtDipForm | undefined; on: boolean }) {
      const still = before.form ?? form;
      const y = run?.y() ?? (before.on ? still.dip : still.rest);
      run?.stop();
      run = playDip(svg, form, planDip(form, change, y, prefersReducedMotion()), () => {
        run = null;
      });
    },
    stop() {
      run?.stop();
      run = null;
    },
  };
}
