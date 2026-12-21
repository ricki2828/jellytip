// Stage 3 mobile UI & motion-performance regression guards (Pixel 8 Pro Capacitor WebView).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = (rel: string) => readFileSync(new URL(rel, import.meta.url), "utf8");

const stylesCss = read("../src/styles.css");
const system2030Css = read("../src/styles/system2030.css");
const tokensCss = read("../src/styles/tokens.css");
const franchiseCss = read("../src/components/FranchiseRow.css");
const posterCss = read("../src/components/PosterCard.css");
const reviewsCss = read("../src/components/Reviews.css");
const iptvCss = read("../src/screens/iptv/iptv.css");
const gameCentreCss = read("../src/screens/iptv/gameCentre.css");
const navTsx = read("../src/components/Nav.tsx");
const liveTvTsx = read("../src/screens/iptv/LiveTv.tsx");
const pruneTsx = read("../src/screens/iptv/ChannelPrune.tsx");
const routerTs = read("../src/lib/router.ts");

test("styles.css does not clobber System 2030 :root legacy aliases from tokens.css", () => {
  assert.match(tokensCss, /--night:\s*var\(--bg-void\)/);
  assert.match(tokensCss, /--pad:\s*var\(--gutter\)/);
  assert.match(tokensCss, /--tabbar-h:\s*62px/);
  for (const prop of ["--night:", "--tile:", "--vanilla:", "--dim:", "--faint:", "--jelly:", "--warm:", "--pad:", "--card-w:", "--tabbar-h:"]) {
    assert.ok(!stylesCss.includes(prop), `styles.css must not redefine ${prop} (owned by tokens.css)`);
  }
  assert.match(stylesCss, /--safe-b:\s*env\(safe-area-inset-bottom,\s*0px\)/);
});

test("system2030.css preserves mobile safe-area insets on .nav, .sub-tabs/.live-tabs, .tabbar, and .cs-sheet", () => {
  assert.match(system2030Css, /\.nav\s*\{[^}]*height:\s*calc\(var\(--nav-h\)\s*\+\s*env\(safe-area-inset-top,\s*0px\)\)/);
  assert.match(system2030Css, /\.sub-tabs,\s*\.live-tabs\s*\{[^}]*margin:\s*calc\(var\(--nav-h\)\s*\+\s*env\(safe-area-inset-top,\s*0px\)\s*\+\s*6px\)/);
  assert.match(system2030Css, /\.tabbar\s*\{[^}]*height:\s*calc\(var\(--tabbar-h\)\s*\+\s*var\(--safe-b,\s*0px\)\)/);
  assert.match(system2030Css, /\.cs-sheet\s*\{[^}]*padding-bottom:\s*calc\(20px\s*\+\s*var\(--safe-b,\s*0px\)\)/);
});

test("system2030.css enforces 44x44px mobile touch targets on sub-tabs and CinemaSheet close button", () => {
  assert.match(system2030Css, /\.sub-tabs a,\s*\.live-tabs a\s*\{[^}]*min-height:\s*44px/);
  assert.match(system2030Css, /\.cs-close::after\s*\{[^}]*content:\s*""[^}]*position:\s*absolute[^}]*inset:\s*-5px/);
});

test("mobile WebView disables full-screen SVG feTurbulence overlay and caps heavy backdrop-filter blurs", () => {
  assert.match(system2030Css, /@media\s*\(max-width:\s*767px\),\s*\(pointer:\s*coarse\)\s*\{\s*body::before\s*\{\s*display:\s*none;\s*\}/);
  const blurBlockIdx = system2030Css.indexOf("/* Mobile/Touch GPU Blur Budget:");
  assert.ok(blurBlockIdx > 0, "mobile blur budget block missing");
  // Verify cascade order: mobile blur budget overrides appear AFTER base rules for .night-ribbon, .cs-scrim, and .cs-sheet
  for (const baseRule of [".night-ribbon {", ".cs-scrim {", ".cs-sheet {"]) {
    const baseIdx = system2030Css.indexOf(baseRule);
    assert.ok(baseIdx >= 0 && blurBlockIdx > baseIdx, `mobile blur budget must come after base ${baseRule}`);
  }
  const blurTail = system2030Css.slice(blurBlockIdx);
  assert.match(blurTail, /\.btn,\s*\.sub-tabs,\s*\.live-tabs,\s*\.night-ribbon,\s*\.cs-scrim\s*\{[^}]*backdrop-filter:\s*none/);
  assert.match(blurTail, /\.cs-sheet\s*\{[^}]*backdrop-filter:\s*blur\(8px\)/);
  assert.match(stylesCss, /@media\s*\(max-width:\s*767px\),\s*\(pointer:\s*coarse\)\s*\{\s*\.card-blur\s*\{\s*filter:\s*blur\(8px\)\s*brightness\(0\.55\)/);
});

test("no transition: all, layout margin transitions, or unguarded mobile card/poster :hover scale", () => {
  assert.ok(!/transition:\s*all\b/.test(system2030Css), "system2030.css must not use transition: all");
  assert.ok(!/transition:[^;]*\bmargin\b/.test(franchiseCss), "FranchiseRow.css must not transition margin");
  assert.match(franchiseCss, /transform:\s*translateX\(4px\)/);
  assert.match(stylesCss, /@media\s*\(hover:\s*hover\)\s*and\s*\(pointer:\s*fine\)\s*\{\s*\.card:hover\s*\{/);
  assert.match(posterCss, /@media\s*\(hover:\s*hover\)\s*and\s*\(pointer:\s*fine\)\s*\{\s*\.poster:hover\s*\{/);
});

test("reduced-motion guards cover ken-burns, iptv-pulse, quote-in, and compositor-only drawer/flash keyframes", () => {
  const heroTrailerIdx = stylesCss.indexOf(".hero-trailer {");
  const reducedMotionIdx = stylesCss.indexOf("@media (prefers-reduced-motion: reduce)");
  assert.ok(heroTrailerIdx >= 0 && reducedMotionIdx > heroTrailerIdx, "styles.css reduced-motion block must come after .hero-trailer");
  assert.match(stylesCss, /@media\s*\(prefers-reduced-motion:\s*reduce\)\s*\{[^}]*\.backdrop-img\.kb[^}]*\.hero-trailer/);
  assert.match(iptvCss, /@media\s*\(prefers-reduced-motion:\s*reduce\)\s*\{[^}]*\.iptv-rec\.recording strong::before/);
  assert.match(reviewsCss, /@media\s*\(prefers-reduced-motion:\s*reduce\)\s*\{[^}]*\.details-quote/);
  assert.ok(!/@keyframes\s+ld-scrim-(in|out)\s*\{[^}]*background:/s.test(iptvCss), "ld-scrim keyframes must animate opacity, not background");
  assert.ok(!/@keyframes\s+ld-highlight\s*\{[^}]*background:/s.test(iptvCss), "ld-highlight keyframe must animate opacity, not background");
  assert.ok(!/@keyframes\s+gc-flash\s*\{[^}]*box-shadow:/s.test(gameCentreCss), "gc-flash keyframe must not animate box-shadow");
  // .livetv-row has sticky .livetv-chan child, so it must not use contain: layout or contain: paint
  assert.ok(!/\.livetv-row\s*\{[^}]*contain:[^;]*(layout|paint)/.test(iptvCss), ".livetv-row must not break sticky channel column");
});

test("scroll handlers use IntersectionObserver / rAF and virtual lists position via translate3d", () => {
  assert.match(navTsx, /new IntersectionObserver\(/);
  assert.match(liveTvTsx, /requestAnimationFrame\(/);
  assert.match(liveTvTsx, /translate3d\(0,\s*\$\{idx \* ROW_H\}px,\s*0\)/);
  assert.match(pruneTsx, /requestAnimationFrame\(/);
  assert.match(pruneTsx, /translate3d\(0,\s*\$\{\(win\.from \+ i\) \* ROW_H\}px,\s*0\)/);
  assert.match(routerTs, /Read phase:/);
  assert.match(routerTs, /Write phase:/);
});
