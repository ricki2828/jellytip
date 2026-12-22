// The Play moment: a sheet of jelly rises over the whole surface with its wave edge leading, the play triangle grows from the
// button to the middle, the content is swapped while the sheet covers everything, and the sheet leaves upwards. 1.09 s.
// The TV has the same plan (JtPlayPlan.kt). No React here; useJtPlayMoment is the hook.
import { JT_DIP_FORMS } from "./dip.gen.ts";
import { JT_ACCENT } from "./dip.ts";
import { prefersReducedMotion } from "./motion.ts";
import { JT_MOVES } from "./moves.gen.ts";

const PLAY = JT_MOVES.play;
const SVG = "http://www.w3.org/2000/svg";

export interface PlayShape {
  /** How far the wave goes to each side of its middle line. */
  rise: number;
  /** The sheet has the wave on both edges, so it is taller than the surface: both must be outside for full cover. */
  height: number;
  /** The sheet's top when it waits below, when it covers everything and when it has left. */
  below: number;
  cover: number;
  gone: number;
  /** The sheet's outline, its top left at 0, 0. */
  d: string;
}

/**
 * The sheet for a surface. The wave keeps the logo's proportion on every screen: three and a half waves from side to side,
 * each eight times as long as it is high from its middle line.
 */
export function playShape(width: number, surface: number): PlayShape {
  const half = width / PLAY.waves / 2;
  const rise = half * 2 * PLAY.amplitude;
  const height = surface + 4 * rise;
  const cover = -2 * rise;
  const halves = Math.round(PLAY.waves * 2);
  const edge = (middle: number, dir: 1 | -1) => {
    const at = (i: number) => middle + (i % 2 ? rise : -rise);
    let d = "";
    for (let i = 0; i < halves; i++) {
      const a = dir > 0 ? i : halves - i;
      const b = a + dir;
      const lean = dir * half * PLAY.handle;
      d += `C${a * half + lean} ${at(a)} ${b * half - lean} ${at(b)} ${b * half} ${at(b)}`;
    }
    return d;
  };
  const right = height - rise + (halves % 2 ? rise : -rise);
  return { rise, height, below: surface + 2, cover, gone: -height - 2, d: `M0 0${edge(rise, 1)}V${right}${edge(height - rise, -1)}Z` };
}

/** The rise is shorter when there is less of it to do. */
export const riseMs = (shape: PlayShape, from: number): number =>
  Math.round(PLAY.riseMs * Math.min(1, Math.abs(shape.cover - from) / (shape.below - shape.cover)));

const y = (v: number) => `translateY(${v}px)`;

function svg(width: number, height: number, d: string, paint: Record<string, string>, viewBox = `0 0 ${width} ${height}`) {
  const el = document.createElementNS(SVG, "svg");
  const path = document.createElementNS(SVG, "path");
  for (const [k, v] of Object.entries({ width, height, viewBox })) el.setAttribute(k, String(v));
  for (const [k, v] of Object.entries({ d, ...paint })) path.setAttribute(k, v);
  el.append(path);
  return el;
}

interface Run {
  swapped: boolean;
  /** Where the sheet's top is now. */
  top(): number;
  /** Take everything off the screen; does not swap. */
  clear(): void;
  swap(): void;
}

export interface JtPlayMoment {
  /**
   * `button` is the play icon on the pressed button (it is hidden meanwhile, the triangle takes its place), or null to grow the
   * triangle in the middle. `onCovered` swaps the content.
   *
   * While an earlier sheet is still on its way to cover the surface this returns false and does nothing: that one is already
   * going to play, and nothing queues. Once it has covered, a new one takes over from where the sheet is.
   */
  play(button: Element | null, onCovered: () => void): boolean;
  /** Stop now: the content is swapped if it has not been, and the sheet is gone. Call it on unmount. */
  cancel(): void;
  readonly running: boolean;
}

/**
 * The moment for one surface. `host` is the element the sheet covers: positioned, and not itself swapped away. Whatever happens,
 * each accepted play calls its onCovered exactly once and the sheet goes away. Reduced motion, `plainCut`, or a host with no
 * size: the swap happens at once and nothing is drawn.
 */
export function createPlayMoment(host: HTMLElement, { plainCut = false } = {}): JtPlayMoment {
  let run: Run | null = null;

  const start = (button: Element | null, onCovered: () => void, old: Run | null) => {
    const box = host.getBoundingClientRect();
    const shape = playShape(box.width, box.height);
    const from = old ? old.top() : shape.below;
    old?.clear();

    const layer = document.createElement("div");
    layer.className = "jt-play";
    layer.setAttribute("aria-hidden", "true");
    const all = document.createElement("div"); // the sheet and the triangle leave together
    const sheet = svg(box.width, shape.height, shape.d, { fill: JT_ACCENT });
    const size = PLAY.markSize;
    const mark = svg(
      size,
      size,
      JT_DIP_FORMS.play.d,
      { fill: "currentColor", stroke: "currentColor", "stroke-width": "1.75", "stroke-linecap": "round", "stroke-linejoin": "round" },
      "0 0 24 24",
    );
    all.append(sheet, mark);
    layer.append(all);

    const animations: Animation[] = [];
    const timers: ReturnType<typeof setTimeout>[] = [];
    let frame = 0;
    const hidden = button as (Element & ElementCSSInlineStyle) | null;
    const me: Run = {
      swapped: false,
      top: () => shape.cover + new DOMMatrixReadOnly(getComputedStyle(all).transform).m42,
      clear() {
        for (const a of animations) {
          a.onfinish = null;
          a.cancel();
        }
        timers.forEach(clearTimeout);
        cancelAnimationFrame(frame);
        layer.remove();
        if (hidden) hidden.style.opacity = "";
        if (run === me) run = null;
      },
      swap() {
        if (me.swapped) return;
        me.swapped = true;
        onCovered();
      },
    };
    /** Then `next`, once: when the animation ends, or soon after it should have if the page was not being drawn. */
    const then = (a: Animation, ms: number, next: () => void) => {
      let called = false;
      const go = () => {
        if (called) return;
        called = true;
        clearTimeout(late);
        next();
      };
      const late = setTimeout(go, ms + 400);
      timers.push(late);
      animations.push(a);
      a.onfinish = go;
    };

    const leave = () => {
      all.style.transform = y(shape.gone - shape.cover);
      const a = all.animate([{ transform: y(0) }, { transform: y(shape.gone - shape.cover) }], { duration: PLAY.leaveMs, easing: PLAY.leaveEasing });
      then(a, PLAY.leaveMs, me.clear);
    };
    const covered = () => {
      timers.push(setTimeout(leave, PLAY.holdMs)); // first, so the sheet leaves even if the swap throws
      me.swap();
    };

    const middle = `translate(${box.width / 2 - size / 2}px, ${box.height / 2 - size / 2}px)`;
    sheet.style.transform = y(shape.cover);
    mark.style.transform = middle;
    host.append(layer);
    run = me;
    const ms = riseMs(shape, from);
    if (old) {
      // The earlier sheet comes back down, triangle and all
      then(all.animate([{ transform: y(from - shape.cover) }, { transform: y(0) }], { duration: ms, easing: PLAY.riseEasing }), ms, covered);
      return;
    }
    const b = button?.getBoundingClientRect();
    const scale = b ? b.height / size : 0;
    const begin = b
      ? `translate(${b.left - box.left + b.width / 2 - size / 2}px, ${b.top - box.top + b.height / 2 - size / 2}px) scale(${scale})`
      : `${middle} scale(0)`;
    if (hidden) hidden.style.opacity = "0";
    mark.classList.add("jt-play-ink");
    then(sheet.animate([{ transform: y(from) }, { transform: y(shape.cover) }], { duration: ms, easing: PLAY.riseEasing }), ms, covered);
    animations.push(
      // The easing is over the whole of the move and not between its frames, as in the drawing the owner picked
      mark.animate([{ transform: begin }, { transform: `${middle} scale(${PLAY.markOver})`, offset: PLAY.markAt }, { transform: `${middle} scale(1)` }], {
        delay: PLAY.markDelayMs,
        duration: PLAY.markMs,
        easing: PLAY.riseEasing,
        fill: "backwards",
      }),
    );
    // In ink while it is still on the cream button, in cream from the frame the sheet has passed it
    const flip = () => {
      if (sheet.getBoundingClientRect().top + 2 * shape.rise < mark.getBoundingClientRect().top) mark.classList.remove("jt-play-ink");
      else frame = requestAnimationFrame(flip);
    };
    frame = requestAnimationFrame(flip);
  };

  return {
    get running() {
      return run !== null;
    },
    play(button, onCovered) {
      const old = run;
      if (old && !old.swapped) return false;
      const { width, height } = host.getBoundingClientRect();
      if (plainCut || prefersReducedMotion() || !width || !height || typeof host.animate !== "function") {
        old?.clear();
        onCovered();
      } else {
        start(button, onCovered, old);
      }
      return true;
    },
    cancel() {
      const old = run;
      old?.clear();
      old?.swap();
    },
  };
}
