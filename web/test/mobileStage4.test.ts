// Stage 4 (Cinema & Sport Delight) guards: sheet swipe physics, sliding tab pill, reduced motion, and the mobile zero-new-blur rule.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dragOffset, exitMs, releaseVelocity, shouldDismiss, SHEET_MAX_PULL, SHEET_OUT_MS } from "../src/lib/sheetPhysics.ts";
import { PILL_BASE_W, pillMetrics, pillTransform } from "../src/lib/slidingPill.ts";
import { THINKING_VERBS, verbAt } from "../src/lib/aiReveal.ts";
import { heroSlideKeyframes } from "../src/lib/stage4Motion.ts";

const read = (rel: string) => readFileSync(new URL(rel, import.meta.url), "utf8");
const css = read("../src/styles/system2030.css");
const sheetTsx = read("../src/components/CinemaSheet.tsx");
const chatCss = read("../src/components/ChatAnswer.css");
const companionCss = read("../src/components/Companion/Companion.css");

const stage4 = css.slice(css.indexOf("/* ===== Stage 4:"), css.indexOf("/* Mobile/Touch GPU Blur Budget:"));

test("dragOffset: 1:1 down, asymptotic rubber band up, never past the cap", () => {
  assert.equal(dragOffset(0), 0);
  assert.equal(dragOffset(120), 120);
  const up = dragOffset(-20);
  assert.ok(up < 0 && up > -20, "upward pull is damped");
  assert.ok(dragOffset(-5000) > -SHEET_MAX_PULL - 1e-9 && dragOffset(-5000) < -SHEET_MAX_PULL * 0.97);
  assert.ok(dragOffset(-40) < dragOffset(-20), "monotonic");
  assert.equal(dragOffset(Number.NaN), 0);
});

test("shouldDismiss: distance threshold, flick, and never for upward / zero-height", () => {
  assert.equal(shouldDismiss(100, 0, 600), false);
  assert.equal(shouldDismiss(211, 0, 600), true, "35% of height");
  assert.equal(shouldDismiss(40, 0.8, 600), true, "short fast flick");
  assert.equal(shouldDismiss(10, 2, 600), false, "tiny flick ignored");
  assert.equal(shouldDismiss(-80, 3, 600), false);
  assert.equal(shouldDismiss(300, 0, 0), false);
  assert.equal(shouldDismiss(35, 2, 600, 5), false, "entrance offset must not count toward the flick minimum");
});

test("releaseVelocity uses the two newest samples (px/ms, down positive)", () => {
  assert.equal(releaseVelocity([]), 0);
  assert.equal(releaseVelocity([{ y: 0, t: 0 }]), 0);
  assert.equal(releaseVelocity([{ y: 0, t: 0 }, { y: 50, t: 100 }]), 0.5);
  assert.equal(releaseVelocity([{ y: 0, t: 5 }, { y: 50, t: 5 }]), 0);
  // pointerup repeating the last move coordinate (same y, ~same t) must not erase a fast swipe
  assert.ok(releaseVelocity([{ y: 0, t: 0 }, { y: 30, t: 16 }, { y: 70, t: 32 }, { y: 70, t: 33 }]) > 1);
  // a genuine pause before lifting reads as stopped
  assert.ok(releaseVelocity([{ y: 0, t: 0 }, { y: 70, t: 20 }, { y: 70, t: 400 }]) === 0);
});

test("exit is asymmetric (220ms out) and instant under reduced motion", () => {
  assert.equal(SHEET_OUT_MS, 220);
  assert.equal(exitMs(false), 220);
  assert.equal(exitMs(true), 0);
  assert.match(stage4, /\.cs-sheet\.open\s*\{\s*animation:\s*cs-slide-x\s+320ms/);
  assert.match(stage4, /\.cs-sheet\.closing\s*\{[^}]*220ms/);
});

test("CinemaSheet stays mounted for the exit, drags via ref (no per-frame state), and has a grabber", () => {
  assert.ok(!/if \(!open\) return null/.test(sheetTsx), "no abrupt unmount");
  assert.match(sheetTsx, /if \(!open && !mounted\) return null/);
  assert.match(sheetTsx, /requestAnimationFrame\(paint\)/);
  assert.match(sheetTsx, /style\.transform = `translate3d\(0, \$\{d\.base \+ dragOffset\(d\.dy\)\}px, 0\)`/);
  assert.ok(!/setDrag\b|setDy|setOffset/.test(sheetTsx), "drag offset must not live in React state");
  assert.match(sheetTsx, /className="cs-grab"/);
  assert.match(sheetTsx, /el\.inert = !open/, "closing sheet is inert");
  assert.match(sheetTsx, /getAnimations\?\.\(\)\.forEach\(\(a\) => a\.cancel\(\)\)/, "a drag during the entrance takes over from the animation");
  assert.match(sheetTsx, /if \(!open\) endDrag\(\)/, "closing mid-drag drops the gesture");
  assert.match(sheetTsx, /the release itself is a sample/, "a finger that stopped before lifting must not flick-dismiss");
});

test("pillMetrics / pillTransform: measured tab box -> translate3d + scaleX", () => {
  assert.equal(pillMetrics(0, 0), null);
  assert.equal(pillMetrics(Number.NaN, 50), null);
  assert.deepEqual(pillMetrics(40, 100), { x: 40, s: 1 });
  assert.deepEqual(pillMetrics(40, 150), { x: 40, s: 1.5 });
  assert.deepEqual(pillMetrics(100, 80, 20), { x: 120, s: 0.4 });
  assert.equal(PILL_BASE_W, 100);
  assert.equal(pillTransform({ x: 12, s: 0.8 }), "translate3d(12px,0,0) scaleX(0.8)");
});

test("pill CSS animates transform only and is wired into all three tab strips", () => {
  assert.match(stage4, /\.pill-ready > \.tab-pill\s*\{\s*transition:\s*transform\s+320ms/);
  assert.match(stage4, /\.pill-ready > \.tab-pill\s*\{\s*transition:\s*none/, "reduced motion turns the glide off");
  for (const f of ["LiveTabs", "WatchTabs", "Nav"]) assert.match(read(`../src/components/${f}.tsx`), /useSlidingPill\(/, f);
});

test("AI reveal: verbs wrap safely; scan is transform-only and static under reduced motion", () => {
  assert.equal(verbAt(0), THINKING_VERBS[0]);
  assert.equal(verbAt(THINKING_VERBS.length), THINKING_VERBS[0]);
  assert.equal(verbAt(-1), THINKING_VERBS[1]);
  assert.equal(verbAt(Number.NaN), THINKING_VERBS[0]);
  assert.match(chatCss, /@keyframes ac-scan\s*\{\s*to\s*\{\s*transform:\s*translate3d/);
  assert.match(chatCss, /@media \(prefers-reduced-motion: reduce\)\s*\{\s*\.ac-scan\s*\{\s*animation:\s*none/);
});

test("hero cross-slide enters from the direction of travel, scorebug springs in and out", () => {
  assert.match(String(heroSlideKeyframes(1)[0].transform), /translate3d\(36px/);
  assert.match(String(heroSlideKeyframes(-1)[0].transform), /translate3d\(-36px/);
  assert.match(companionCss, /\.cp-bug\.out\s*\{[^}]*cp-bug-out/);
  assert.match(companionCss, /@keyframes cp-bug-spring[\s\S]*translate3d/);
  assert.match(read("../src/components/Companion/Scorebug.tsx"), /<Odo value=/);
  assert.match(read("../src/components/LiveMatchHero.tsx"), /<Odo value=/);
});

test("reduced motion kills sheet, pill, press scale and toast exit animation", () => {
  const rm = stage4.slice(stage4.lastIndexOf("@media (prefers-reduced-motion: reduce)"));
  for (const sel of [".cs-sheet.closing", ".cs-scrim.closing", ".bc-toast.out", ".card.card:active"]) assert.ok(rm.includes(sel), sel);
});

test("zero NEW backdrop-filter / filter blur in Stage 4 CSS, and Stage 3 blur budget still last", () => {
  const blocks = [stage4, chatCss.slice(chatCss.indexOf("/* Stage 4:")), companionCss];
  for (const b of blocks) assert.ok(!/backdrop-filter|filter:\s*blur|-webkit-backdrop/.test(b), "no blur in Stage 4 additions");
  const budget = css.indexOf("/* Mobile/Touch GPU Blur Budget:");
  assert.ok(budget > css.indexOf("/* ===== Stage 4:"), "blur budget stays after Stage 4 rules");
  assert.ok(!/transition:\s*all\b/.test(css));
  assert.ok(!/transition:[^;]*\b(width|height|left|top|margin)\b/.test(stage4.replace(/\.cs-sheet\.closing\.drag-out[^}]*}/, "")), "no layout transitions in Stage 4");
});

test("toast exit timing sits inside the parent's SHOW_MS window", () => {
  const t = read("../src/components/BroadcastToast.tsx");
  assert.match(t, /SHOW_MS - TOAST_OUT_MS/);
  assert.match(read("../src/lib/alertPolicy.ts"), /export const SHOW_MS = 4000/);
});
