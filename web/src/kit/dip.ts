// The dip: the coat's wave rises or falls inside the icon's outline. No React here.
// At rest an icon is its static drawing; the wave exists only while it moves, and stops exactly where the drawing has it.
// The plans are the same as the TV's (JtMovePlan.kt); their numbers come from design/kit/direction.json.
import { JT_DIP, JT_DIP_FORMS, type JtDipForm } from "./dip.gen.ts";
import { JT_MOVES } from "./moves.gen.ts";
import { JT_EASINGS, jtAnimate, prefersReducedMotion } from "./motion.ts";

export const JT_ACCENT = "var(--accent-jelly)";

/** How off to on moves: the plain dip, "Get it" (slower, with jtBadgeDip) or listening (up, then one whole wave goes by). */
export type JtTurnOn = "dip" | "get" | "listen";

export interface DipChange {
  /** The drawing itself was swapped (add to check, play to pause). */
  iconChanged: boolean;
  on: boolean;
  /** Turning off is instant: another item took over (tabs, the rail). */
  offAtOnce: boolean;
  /** For a plain off to on; a new icon always arrives the same way. */
  turnOn?: JtTurnOn;
}

/** The wave stands at height `y`, `x` sideways, at `at` (0 to 1 of the time), and got there by `easing` (default linear). */
export interface DipKey {
  at: number;
  y: number;
  x: number;
  easing?: string;
}

/** `dipped`: the coat is in the accent while it moves. Reduced motion has no wave: `fade` the coat in, or `hold` it a moment. */
export type DipMove =
  | { kind: "none" }
  | { kind: "fade" }
  | { kind: "hold"; ms: number }
  | { kind: "wave"; keys: DipKey[]; ms: number; dipped: boolean };

/** Where the wave is now. `x` is 0 unless it was caught part way across. */
export interface DipAt {
  y: number;
  x: number;
}

export function dipForm(name: string, small: boolean): JtDipForm | undefined {
  return (small ? JT_DIP_FORMS[`${name}.sm`] : undefined) ?? JT_DIP_FORMS[name];
}

/** One wave of this drawing, crest to crest: shifted by it, the picture is the same. */
export const waveLength = (small: boolean): number => (small ? JT_MOVES.waveLengthSmall : JT_MOVES.waveLength);

const still = (form: JtDipForm, on: boolean) => (on ? form.dip : form.rest);

/** To just past `end`, then back to it. A wave caught part way across goes on to the end of its length. */
function settle(from: DipAt, over: number, end: number, ms: number, dipped: boolean, length: number): DipMove {
  const x = from.x === 0 ? 0 : length;
  return {
    kind: "wave",
    keys: [
      { at: 0, ...from },
      { at: JT_DIP.split, y: over, x, easing: JT_EASINGS.cinema },
      { at: 1, y: end, x, easing: JT_DIP.setEasing },
    ],
    ms,
    dipped,
  };
}

/** What a change of icon or of on plays. `now` is where the wave is, moving or not: an interrupted move carries on from there. */
export function planDip(form: JtDipForm, change: DipChange, now: DipAt, reduced: boolean, length: number): DipMove {
  const { iconChanged, on, offAtOnce, turnOn = "dip" } = change;
  if (!on && offAtOnce) return { kind: "none" };
  if (reduced) return { kind: on && !iconChanged ? "fade" : "none" };
  const end = still(form, on);
  if (iconChanged) return settle({ y: JT_DIP.empty, x: 0 }, end - JT_DIP.overshoot, end, on ? JT_DIP.arriveMs : JT_DIP.surgeMs, on, length);
  if (on && turnOn === "listen") {
    const { at, waves, lastEasing, ms } = JT_MOVES.listen;
    return {
      kind: "wave",
      keys: [
        { at: 0, ...now },
        { at: at[1], y: end, x: Math.max(now.x, length * waves[1]), easing: JT_EASINGS.cinema },
        { at: at[2], y: end, x: Math.max(now.x, length * waves[2]) },
        { at: 1, y: end, x: length, easing: lastEasing },
      ],
      ms,
      dipped: true,
    };
  }
  const over = on ? end - JT_DIP.overshoot : end + JT_DIP.overshoot; // past the line in the direction of travel
  return settle(now, over, end, on && turnOn === "get" ? JT_MOVES.get.ms : JT_DIP.dipMs, on, length);
}

/**
 * Focus has arrived: the coat comes up to where it already belongs, from the bottom, or from a little below its line when the
 * icon is on. `now` is a wave in flight, or null; then it goes on from there instead.
 */
export function planSurge(form: JtDipForm, on: boolean, now: DipAt | null, reduced: boolean, length: number): DipMove {
  if (reduced) return { kind: "none" };
  const end = still(form, on);
  const from = now ?? { y: on ? form.dip + JT_MOVES.surge.fromOn : JT_DIP.empty, x: 0 };
  return settle(from, end + Math.sign(end - from.y) * JT_DIP.overshoot, end, JT_DIP.surgeMs, on, length);
}

/** Skip 10 seconds: up to the dipped line and back, in the accent. Reduced motion shows the dipped coat for the first half. */
export function planTick(form: JtDipForm, on: boolean, now: DipAt, reduced: boolean, length: number): DipMove {
  const { ms, split } = JT_MOVES.tick;
  if (reduced) return { kind: "hold", ms: ms * split };
  const x = now.x === 0 ? 0 : length;
  return {
    kind: "wave",
    keys: [
      { at: 0, ...now },
      { at: split, y: form.dip, x, easing: JT_EASINGS.cinema },
      { at: 1, y: still(form, on), x, easing: JT_DIP.setEasing },
    ],
    ms,
    dipped: true,
  };
}

export interface DipRun {
  /** Where the wave is this instant, or null when this run has no wave. */
  now(): DipAt | null;
  /** Drop the move and show the static drawing. */
  stop(): void;
}

type Styled = Element & ElementCSSInlineStyle;

const place = (form: JtDipForm, { x, y }: DipAt) => `translate(${form.phase + x}px, ${y}px)`;

/**
 * Play one move on a JtDipIcon's svg. It holds the parts and, beneath them, `.jt-dip` (the clipped group, hidden by its
 * display attribute) around `.jt-dip-wave`. Inline styles are set for the length of the move only.
 */
export function playDip(svg: Element, form: JtDipForm, move: DipMove, done: () => void): DipRun | null {
  if (move.kind === "none") return null;
  const one = (selector: string) => svg.querySelector<Styled>(selector);
  const coat = one(".jt-p-coat");
  const rest = one(".jt-p-coatrest");
  const layer = one(".jt-dip");
  const wave = one(".jt-dip-wave");
  if (!coat || !rest || !layer || !wave) return null;

  const end = move.kind === "wave" ? place(form, move.keys[move.keys.length - 1]) : "";
  const animation =
    move.kind === "fade"
      ? jtAnimate(coat, [{ opacity: 0 }, { opacity: 1 }], "micro", "linear")
      : move.kind === "hold"
        ? // Nothing changes: it is the clock for how long the coat shows
          (coat.animate?.([{ opacity: 1 }, { opacity: 1 }], { duration: move.ms }) ?? null)
        : jtAnimate(
            wave,
            // Web Animations puts an easing on the frame it leaves, the plan on the frame it reaches
            move.keys.map((key, i) => ({ offset: key.at, transform: place(form, key), easing: move.keys[i + 1]?.easing ?? "linear" })),
            move.ms,
            "linear",
          );
  if (!animation) return null;

  if (move.kind === "fade") {
    rest.style.opacity = "1"; // stays under the coat until the coat is solid
  } else if (move.kind === "hold") {
    coat.style.opacity = "1";
    coat.style.fill = JT_ACCENT;
    rest.style.opacity = "0";
  } else {
    layer.style.display = "inline";
    wave.style.transform = end;
    wave.style.fill = move.dipped ? JT_ACCENT : "currentColor";
    coat.style.opacity = rest.style.opacity = "0";
  }
  const stop = () => {
    animation.onfinish = null;
    animation.cancel();
    layer.style.display = wave.style.transform = wave.style.fill = coat.style.opacity = coat.style.fill = rest.style.opacity = "";
  };
  animation.onfinish = () => {
    stop();
    done();
  };
  return {
    now() {
      if (move.kind !== "wave") return null;
      const m = new DOMMatrixReadOnly(getComputedStyle(wave).transform);
      return { y: m.m42, x: Math.max(0, m.m41 - form.phase) };
    },
    stop,
  };
}

/** One icon's moves, one at a time and never queued. JtDipIcon owns one per instance. */
export function createDip() {
  let run: DipRun | null = null;
  const start = (svg: Element, form: JtDipForm, move: DipMove) => {
    run?.stop();
    run = playDip(svg, form, move, () => {
      run = null;
    });
  };
  return {
    /** `before` is the form and state shown until now: where the coat stands when nothing is moving. */
    change(svg: Element, form: JtDipForm, change: DipChange, before: { form: JtDipForm | undefined; on: boolean }, small = false) {
      const now = run?.now() ?? { y: still(before.form ?? form, before.on), x: 0 };
      start(svg, form, planDip(form, change, now, prefersReducedMotion(), waveLength(small)));
    },
    surge(svg: Element, form: JtDipForm, on: boolean, small = false) {
      const move = planSurge(form, on, run?.now() ?? null, prefersReducedMotion(), waveLength(small));
      if (move.kind !== "none") start(svg, form, move); // else leave a fade that is running alone
    },
    tick(svg: Element, form: JtDipForm, on: boolean, small = false) {
      const now = run?.now() ?? { y: still(form, on), x: 0 };
      start(svg, form, planTick(form, on, now, prefersReducedMotion(), waveLength(small)));
    },
    stop() {
      run?.stop();
      run = null;
    },
  };
}
