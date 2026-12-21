# Jellytip Mobile UI & Motion Performance Plan (Stage 3)

Written against: `82f15cda` (branch `jellytip-web`, Android phone Capacitor WebView `<= 767px`, Pixel 8 Pro target).
Scope: `web/src/` mobile web UI only — Home carousels, Sport/Fixtures views, Live TV channel switcher/EPG grids, modals/drawers (`CinemaSheet`), navigation chrome, transitions, and scroll-linked effects. Android TV Compose app and `phonefix2030` (`b6ccfac0`) are untouched.

---

## Part 1 — UI Audit (`improve-ui`)

## Design language

Jellytip System 2030 defines a unified obsidian cinema design language in `web/src/styles/tokens.css` (`--bg-void: #08080a`, `--surface-1: #111114`, `--surface-2: #18181d`, `--ink-primary: #f2f0ec`, `--accent-jelly: #e2264d`, `--accent-gold: #e8b838`, `--font-cinema: "Instrument Sans"`, `--font-broadcast: "Barlow Condensed"`, `--gutter: 18px`, `--nav-h: 68px`, `--tabbar-h: 62px`). On phones (`<= 767px` / `<= 760px`), navigation collapses into a top bar with notch/status-bar clearance (`env(safe-area-inset-top)`) and a fixed 5-room bottom tab bar with Android gesture-bar clearance (`--safe-b: env(safe-area-inset-bottom, 0px)`). Phone touch targets are governed by a binding 44 × 44 CSS px floor (`web/src/styles.css:2702-2749`, enforced by `web/test/touchTargets.test.ts`), and legacy CSS custom properties (`--night`, `--tile`, `--vanilla`, `--dim`, `--faint`, `--jelly`, `--warm`, `--pad`, `--card-w`) are documented as direct aliases to System 2030 tokens (`web/src/styles/tokens.css:4-6, 103-113`).

## Findings

| Surface / component | Problem | Severity | Cause | Fix | Confidence |
| --- | --- | --- | --- | --- | --- |
| Mobile chrome: `.nav`, `.tabbar`, `.live-tabs` / `.sub-tabs`, and `.cs-sheet` (`web/src/styles/system2030.css:140-145, 196-214, 270-278, 632-642`) | Top nav and Live/Watch sub-tabs lose `env(safe-area-inset-top)` clearance and collide with the Pixel 8 Pro status bar/cutout; `.tabbar` sets fixed border-box `height: var(--tabbar-h)` while inheriting `padding-bottom: var(--safe-b)`, crushing the 50 px tab links into the gesture bar; phone `.cs-sheet` omits `var(--safe-b)` bottom padding | Critical | `web/src/main.tsx:9-11` loads `system2030.css` after `styles.css` with equal selector specificity, overwriting safe-area rules in `styles.css:1500, 1540, 1556` (while `iptv.css:287-290` still relies on `.live-tabs` clearing the notch) | Restore safe-area math in `system2030.css` phone media query: add `env(safe-area-inset-top, 0px)` to `.nav` height/top-padding and `.sub-tabs`/`.live-tabs` top margin; make `.tabbar` `height: calc(var(--tabbar-h) + var(--safe-b, 0px))`; add `padding-bottom: calc(20px + var(--safe-b, 0px))` to mobile `.cs-sheet` | High |
| Global token cascade across all legacy-alias screens (`web/src/styles.css:9-20, 1482-1486` vs `web/src/styles/tokens.css:4-6, 103-126`) | Every screen using `--night`, `--tile`, `--vanilla`, `--dim`, `--warm`, `--pad`, `--card-w`, or `--tabbar-h` (Home rows, Live TV, Sport/Fixtures, GameCentre, Details) silently renders pre-2030 colors (`#0a0a0a`, `#141414`, `#ffb74d`), mismatched `16px` vs `18px` phone gutter, and `58px` vs `62px` tabbar height | High | `web/src/main.tsx:9-10` imports `tokens.css` before `styles.css`; `styles.css:9-20` and `1482-1486` redeclare `:root` legacy variables and overwrite the System 2030 alias mappings | Remove the duplicate `:root` color/spacing redefinitions from `styles.css:9-20` and redundant `--pad`/`--card-w`/`--tabbar-h` overrides in `styles.css:1482-1485` (retaining `--safe-b` and `color-scheme: dark`) so `tokens.css` is the single source of truth | High |
| Phone sub-tabs & CinemaSheet close control (`web/src/styles/system2030.css:219-226, 532-543`) | Watch/Live sub-tab pills shrink to `32px` tall and `.cs-close` renders at `34 × 34px` with no invisible hit-area expansion, breaking the 44 × 44 px phone tap floor | High | `system2030.css:225` (`min-height: 32px`) overrides `styles.css:1546` (`min-height: 44px`), and `system2030.css:532-536` defines `.cs-close` without the `::after` hit-target pattern used by `.sheet-x` in `styles.css:2738-2742` | In `system2030.css` `@media (max-width: 767px)`, restore `.sub-tabs a, .live-tabs a { min-height: 44px; }` and add `position: relative` + `.cs-close::after { content: ""; position: absolute; inset: -5px; }` (44 × 44 px hit area) | High |

## Improve first

Fix the `system2030.css` mobile safe-area inset overrides (`.nav`, `.tabbar`, `.live-tabs`/`.sub-tabs`, `.cs-sheet`) together with removing the clobbering `:root` block in `styles.css:9-20` — these two cascade regressions directly affect every phone screen on Pixel 8 Pro and unlock accurate layout measurements for all subsequent polish and touch-target verification.

---

## Part 2 — Motion Performance Audit (`fixing-motion-performance`)

All findings below are verified against `82f15cda` for Chromium Android WebView (Pixel 8 Pro 120 Hz):

### P0 — Critical Scroll & Frame-Budget Blockers

| # | Location | Violation & 1-Sentence Why | Concrete Fix (Existing Stack) |
| --- | --- | --- | --- |
| M1 | `web/src/styles/system2030.css:24-32` | `body::before` paints a `position: fixed; inset: 0; z-index: 90` inline SVG `<feTurbulence type='fractalNoise'>` overlay across every pixel of the viewport, forcing continuous full-screen GPU overdraw and noise compositing on every scroll and video frame. | Disable on mobile/touch (`@media (max-width: 767px), (pointer: coarse) { body::before { display: none; } }`); keep desktop subtle or bake into a static PNG tile. |
| M2 | `web/src/styles/system2030.css:55-56, 148-149, 208-209, 275-276, 402-403, 485-486, 500-501` & `web/src/styles.css:561-564` | Stacks `backdrop-filter: blur(14px–28px)` on every `.btn` inside scrolling lists, on `.nav.solid` (`22px`), `.sub-tabs`/`.live-tabs` (`16px`), `.tabbar` (`22px`), `.night-ribbon` (`24px`), and simultaneously on `.cs-scrim` (`8px`) + `.cs-sheet` (`28px`) during sheet slide animation, plus `filter: blur(16px)` on `.card-blur` inside scrolling carousels, forcing multi-pass readbacks on every frame. | Inside `@media (max-width: 767px), (pointer: coarse)`: set `backdrop-filter: none; -webkit-backdrop-filter: none;` on `.btn`, `.sub-tabs`, `.live-tabs`, `.night-ribbon`, and `.cs-scrim` using translucent obsidian (`rgba(14, 14, 18, 0.94)`); cap `.nav.solid`, `.tabbar`, and `.cs-sheet` blur at `<= 8px` (or solid glass); cap `.card-blur` to `blur(8px) brightness(0.55)`. |
| M3 | `web/src/screens/iptv/ChannelPrune.tsx:116-119` | `onScroll={(e) => setScroll(e.currentTarget.scrollTop)}` triggers a synchronous React state re-render on every scroll pixel (up to 120×/s on Pixel 8 Pro) and positions every virtual row with layout property `top: (win.from + i) * ROW_H`. | Throttle scroll reads with a `requestAnimationFrame` guard + row-index delta check (only `setScroll` when `Math.floor(top / ROW_H)` changes), position rows with `transform: translate3d(0, ${(win.from + i) * ROW_H}px, 0)` (with `top: 0`), and add `contain: layout style paint` on `.prune-row`. |
| M4 | `web/src/screens/iptv/LiveTv.tsx:225-230, 490, 511` | `onScroll` reads `el.scrollTop` & `el.clientHeight` synchronously on every scroll tick without `rAF` throttling, and virtualized `.livetv-row` elements position via layout `style={{ top: idx * ROW_H }}` instead of compositor `transform`. | Coalesce `onScroll` reads inside a single `requestAnimationFrame` callback (updating React state only when the visible `[start, end]` window changes), switch `.livetv-row` positioning to `transform: translate3d(0, ${idx * ROW_H}px, 0)` with `top: 0`, and add `contain: layout style paint` on `.livetv-row`. |
| M5 | `web/src/components/Nav.tsx:83-88` | Attaches a global `window.addEventListener("scroll", () => setScrolled(window.scrollY > 32), { passive: true })` that reads `window.scrollY` on every scroll event across the entire app. | Replace with a 1-element `IntersectionObserver` observing a 32 px top sentinel (or `document.body` top marker) so `scrolled` flips only when crossing the 32 px threshold with zero per-frame scroll-handler work. |
| M6 | `web/src/lib/router.ts:146-167` | `restore()`'s `tick()` interleaves DOM layout reads (`r.el.scrollWidth`, `r.el.clientWidth`, `a.box.getBoundingClientRect().top`, `document.documentElement.scrollHeight`) with layout writes (`r.el.scrollLeft = ...`, `window.scrollTo(...)`) in the same frame loop, causing forced synchronous reflows on route restoration. | Split `tick()` into a **Read phase** (measure all row widths/scrollWidths + anchor `getBoundingClientRect()` + `scrollHeight`) followed by a **Write phase** (apply all `scrollLeft` and `window.scrollTo` mutations together). |

### P1 — High-Impact Non-Compositor Transitions, Touch Hover Leaks & Reduced-Motion Gaps

| # | Location | Violation & 1-Sentence Why | Concrete Fix (Existing Stack) |
| --- | --- | --- | --- |
| M7 | `web/src/styles/system2030.css:232, 415, 782` | Uses `transition: all ...` on `.sub-tabs a, .live-tabs a`, `.ribbon-slot`, and `.jv-strip-step`, forcing Chromium to check/interpolate every style change including layout properties. | Replace `transition: all` with explicit properties: `transition: color var(--dur-micro) var(--ease-cinema), background-color var(--dur-micro) var(--ease-cinema)` (plus `transform` / `border-color` only where actually animated). |
| M8 | `web/src/components/FranchiseRow.css:89-95` | Animates `margin-left: 6px` -> `10px` via `transition: margin 0.15s ease`, triggering layout reflow on hover/focus. | Remove `margin` from transition; keep static `margin-left: 6px` and animate `transform: translateX(4px)` with `transition: transform 0.15s ease, color 0.15s ease`. |
| M9 | `web/src/styles/system2030.css:57, 357`, `web/src/styles.css:528, 535-539`, `web/src/components/PosterCard.css:12, 53-57`, `web/src/screens/iptv/gameCentre.css:12` | Transitions `box-shadow` and `filter` on scrolling cards/buttons, and leaves `.card:hover` (`scale(1.04)`) and `.poster:hover` (`scale(1.04)`) unguarded by `@media (hover: hover) and (pointer: fine)` so touch taps stick in hovered scale state on Android WebView. | Wrap `.card:hover` and `.poster:hover` scale/shadow rules in `@media (hover: hover) and (pointer: fine)`; remove `box-shadow` and `filter` from high-frequency card `transition` lists (use `transform` + `opacity` pseudo-element ring or static focus border). |
| M10 | `web/src/styles.css:713-726`, `web/src/components/LiveMatchHero.css:157-169`, `web/src/screens/iptv/iptv.css:264-270`, `web/src/components/Reviews.css:170-177` | `.backdrop-img.kb` (`ken-burns` 24s infinite) and `.iptv-rec.recording strong::before` (`iptv-pulse` 1.4s infinite) plus `fade-in`/`quote-in` lack `@media (prefers-reduced-motion: reduce)` guards (unlike `tokens.css:129` which only zeros `--dur-*`), and `.backdrop-img.kb` / `.lh-art` (`lh-pan` 32s infinite) never pause when scrolled off-screen. | Add `@media (prefers-reduced-motion: reduce)` disabling `ken-burns`, `fade-in`, `iptv-pulse`, and `quote-in`; toggle `.paused` (`animation-play-state: paused`) via `IntersectionObserver` on `.backdrop-img.kb` and `.lh-art` when out of viewport (or disable infinite pan on mobile `<= 767px`). |

### P2 — Secondary Paint-Only Keyframes (Fix While Touching `iptv.css` / `gameCentre.css`)

| # | Location | Violation & 1-Sentence Why | Concrete Fix (Existing Stack) |
| --- | --- | --- | --- |
| M11 | `web/src/screens/iptv/iptv.css:1496-1510, 1536-1543`, `web/src/screens/iptv/gameCentre.css:27-28` | `ld-scrim-in` / `ld-scrim-out` and `ld-highlight` animate `background` (paint every frame), and `gc-flash` animates multi-layer `box-shadow` for 2.5 s on live score updates. | Animate `opacity` on a solid scrim color for `ld-scrim-in`/`ld-scrim-out`; use `opacity` on a `::before` highlight overlay for `ld-highlight` and `gc-flash` instead of interpolating `background`/`box-shadow`. |

---

## Part 3 — Self-Contained Implementation Plan

### Goal

Restore System 2030 visual/safe-area/touch-target integrity and eliminate P0/P1 scroll and compositing jank across Jellytip's mobile web UI (`<= 767px` Android Capacitor WebView on Pixel 8 Pro) without modifying Android TV Compose or `phonefix2030`.

### Evidence chain

- **Contract:**
  - `web/src/styles/tokens.css:4-6, 103-126` (System 2030 canonical tokens & legacy aliases, `--gutter: 18px`, `--tabbar-h: 62px`).
  - `web/src/styles.css:1480-1559` (phone safe-area clearance contract for `.nav`, `.live-tabs`, `.tabbar`) and `web/src/screens/iptv/iptv.css:287-290` (`.live-tabs + .iptv-page` assuming `.live-tabs` clears `env(safe-area-inset-top)`).
  - `web/src/styles.css:2702-2749` + `web/test/touchTargets.test.ts` (44 × 44 CSS px phone touch-target floor).
- **Rendered evidence (source & cascade proof against `82f15cda`):**
  - `web/src/main.tsx:9-11` imports `tokens.css` -> `styles.css` -> `system2030.css`, proving `styles.css:9-20, 1482-1485` overwrites `tokens.css` aliases and `system2030.css:140-145, 201, 225, 270-278, 532-536, 632-642` overwrites `styles.css` safe-area and 44 px rules.
  - `web/src/styles/system2030.css:24-32, 55-56, 148-149, 208-209, 232, 275-276, 402-403, 415, 485-486, 500-501, 782` proves fixed SVG noise overdraw, stacked `backdrop-filter: blur(14–28px)`, and `transition: all`.
  - `web/src/screens/iptv/ChannelPrune.tsx:116-119`, `web/src/screens/iptv/LiveTv.tsx:225-230, 490, 511`, `web/src/components/Nav.tsx:83-88`, `web/src/lib/router.ts:146-167` prove unthrottled scroll handlers, layout `top` virtualization, and read/write layout thrashing.
- **Correction:** Fix CSS cascade ownership at the source (`styles.css` + `system2030.css`), constrain mobile compositing/blur, compositor-promote virtual lists & scroll listeners, and lock down regressions in unit/CSS tests.

### Design decision

- **Preserve** System 2030 visual identity (obsidian `#08080a` / `#111114`, warm alabaster `#f2f0ec`, jelly crimson `#e2264d`, broadcast gold `#e8b838`, 5-room bottom tab bar, CinemaSheet bottom drawer, desktop glass aesthetics).
- **Change** only mobile-broken cascade rules (`styles.css` duplicate `:root`, `system2030.css` safe-area/touch-target overrides) and frame-budget killers (mobile SVG grain, stacked heavy blurs, unthrottled scroll handlers, layout `top` virtualization, `transition: all`, unguarded mobile `:hover`, missing `prefers-reduced-motion` guards).
- **Breakpoint alignment:** Keep `@media (max-width: 767px)` consistent in `tokens.css` and `system2030.css`; keep landscape phone clause `(hover: none) and (pointer: coarse) and (max-height: 520px)` in `styles.css` for safe-area support in landscape too.

### Reuse

- Existing CSS token file: `web/src/styles/tokens.css` (already defines `--bg-void`, `--surface-1`, `--gutter`, `--nav-h`, `--tabbar-h`, `--z-*`, `--dur-*`, `--ease-cinema`).
- Existing 44 × 44 px invisible hit-area exemplar: `web/src/styles.css:2737-2742` (`.info-btn::after, .sheet-x::after { content: ""; position: absolute; inset: -7px; }`).
- Existing touch-target regression suite: `web/test/touchTargets.test.ts`.
- Existing media-query helper: `web/src/lib/device.ts` (`PHONE_QUERY`).

### Changes

#### 1. `web/src/styles.css`
- **Lines 9-21:** Remove duplicate `:root` redefinitions of `--night`, `--tile`, `--vanilla`, `--dim`, `--faint`, `--jelly`, `--warm`, `--pad`, `--card-w`, `--text` (keep `color-scheme: dark;` or leave to `tokens.css:10`).
- **Lines 1482-1487:** Inside phone `@media`, remove redundant `--pad: 16px;`, `--card-w: 216px;`, `--tabbar-h: 58px;` so `tokens.css:116-127` (`--gutter: 18px`, `--tile-w: 216px`, `--tabbar-h: 62px`) owns mobile sizing; keep `--safe-b: env(safe-area-inset-bottom, 0px);`.
- **Lines 528, 535-539:** Remove `box-shadow` from `.card` transition; wrap `.card:hover` transform/shadow inside `@media (hover: hover) and (pointer: fine)`.
- **Lines 561-564:** Cap `.card-blur` to `filter: blur(8px) brightness(0.55);` on mobile/coarse pointers.
- **Lines 713-728:** Add `@media (prefers-reduced-motion: reduce) { .backdrop-img.kb { animation: none; } .fade-in { animation: none; } }` and support `.backdrop-img.kb.offscreen { animation-play-state: paused; }`.

#### 2. `web/src/styles/system2030.css`
- **Lines 24-32:** Add `@media (max-width: 767px), (pointer: coarse) { body::before { display: none; } }` to eliminate full-viewport SVG `feTurbulence` overdraw on mobile.
- **Lines 55-57, 148-149, 208-209, 275-276, 402-403, 485-486, 500-501:** Under `@media (max-width: 767px), (pointer: coarse)`, strip `backdrop-filter` from `.btn`, `.sub-tabs`, `.live-tabs`, `.night-ribbon`, and `.cs-scrim` (use opaque/high-alpha obsidian surfaces `rgba(14, 14, 18, 0.94)`); cap `.nav.solid`, `.tabbar`, and `.cs-sheet` `backdrop-filter` to `blur(8px)`. Remove `box-shadow` from `.btn` (`line 57`) and `.card` (`line 357`) transitions.
- **Lines 140-145, 196-226, 269-294, 532-543, 632-647 (Safe-Area + 44 px Touch Targets):**
  - Under `@media (max-width: 767px), (hover: none) and (pointer: coarse) and (max-height: 520px)`:
    - `.nav`: `height: calc(var(--nav-h) + env(safe-area-inset-top, 0px)); padding: env(safe-area-inset-top, 0px) max(var(--gutter), env(safe-area-inset-right, 0px)) 0 max(var(--gutter), env(safe-area-inset-left, 0px));`
    - `.sub-tabs, .live-tabs`: `margin: calc(var(--nav-h) + env(safe-area-inset-top, 0px) + 6px) var(--gutter) 12px;`
    - `.sub-tabs a, .live-tabs a`: `min-height: 44px;`
    - `.tabbar`: `height: calc(var(--tabbar-h) + var(--safe-b, 0px)); padding: 4px env(safe-area-inset-right, 0px) var(--safe-b, 0px) env(safe-area-inset-left, 0px);`
    - `.cs-sheet`: `padding-bottom: calc(20px + var(--safe-b, 0px));`
    - `.cs-close`: `position: relative;` + `.cs-close::after { content: ""; position: absolute; inset: -5px; }` (44 × 44 px hit area, matching `.sheet-x::after`).
- **Lines 232, 415, 782:** Replace `transition: all` with explicit compositor/color properties (`color`, `background-color`, `transform`, `opacity`, `border-color`).

#### 3. Component & Screen CSS (`FranchiseRow.css`, `PosterCard.css`, `LiveMatchHero.css`, `Reviews.css`, `iptv.css`, `gameCentre.css`)
- **`web/src/components/FranchiseRow.css:89-95`:** Replace `margin-left` transition with `transform: translateX(4px)` (`transition: transform 0.15s ease, color 0.15s ease`).
- **`web/src/components/PosterCard.css:12, 53-57`:** Remove `box-shadow` from transition; wrap `.poster:hover` in `@media (hover: hover) and (pointer: fine)`.
- **`web/src/components/LiveMatchHero.css:157-169`:** Add `.lh-art.offscreen { animation-play-state: paused; }` (and optionally disable infinite pan on `@media (max-width: 767px)`).
- **`web/src/components/Reviews.css:170-177`:** Add `@media (prefers-reduced-motion: reduce) { .details-quote { animation: none; } }`.
- **`web/src/screens/iptv/iptv.css:264-270, 1496-1510, 1536-1543`:** Add `prefers-reduced-motion: reduce` guard for `iptv-pulse`; convert `ld-scrim-in`/`ld-scrim-out` to `opacity` animation on solid scrim color; convert `ld-highlight` to `opacity` on `::before` pseudo-element; add `contain: layout style paint;` to `.livetv-row` and `.prune-row`.
- **`web/src/screens/iptv/gameCentre.css:12, 27-29`:** Remove `box-shadow` from `.gc-card` transition; replace `gc-flash` `box-shadow` keyframe with `opacity` animation on a `::after` ring pseudo-element.

#### 4. Scroll & Virtualization TypeScript (`Nav.tsx`, `LiveTv.tsx`, `ChannelPrune.tsx`, `router.ts`)
- **`web/src/components/Nav.tsx:83-88`:** Replace global `window.addEventListener("scroll", ...)` with an `IntersectionObserver` watching a 32 px top sentinel (fallback safe if `IntersectionObserver` is unavailable in jsdom tests).
- **`web/src/screens/iptv/LiveTv.tsx:225-230, 490, 511`:** Coalesce `onScroll` with `requestAnimationFrame` + only update state when the computed visible row slice `[start, end]` actually changes; switch `.livetv-row` inline style from `top: idx * ROW_H` to `top: 0, transform: \`translate3d(0, ${idx * ROW_H}px, 0)\``.
- **`web/src/screens/iptv/ChannelPrune.tsx:116-119`:** Coalesce `onScroll` with `requestAnimationFrame` + row-bucket delta check (only `setScroll` when `Math.floor(scrollTop / ROW_H)` changes); switch `.prune-row` inline style from `top: (win.from + i) * ROW_H` to `top: 0, transform: \`translate3d(0, ${(win.from + i) * ROW_H}px, 0)\``.
- **`web/src/lib/router.ts:146-167`:** Batch all DOM reads (`scrollWidth`, `clientWidth`, `getBoundingClientRect().top`, `scrollHeight`) before performing any DOM writes (`scrollLeft = ...`, `window.scrollTo(...)`) inside `restore()`'s `tick()`.

#### 5. Tests (`web/test/`)
- Extend `web/test/touchTargets.test.ts` (or add `web/test/mobileCascade.test.ts`) to assert:
  - `styles.css` does not redeclare System 2030 `:root` color/spacing aliases after `tokens.css`.
  - Phone `.nav`, `.tabbar`, `.live-tabs`/`.sub-tabs`, and `.cs-sheet` preserve `env(safe-area-inset-top)` / `var(--safe-b)` in the final cascade.
  - Phone `.sub-tabs a`, `.live-tabs a`, and `.cs-close` meet the 44 × 44 px target rule.
  - No `transition: all` or unguarded `body::before` SVG filter on mobile `<= 767px`.
  - Unit tests for `router.ts` batched restore and `Nav.tsx` sentinel behavior.

### Scope

- **In scope:** `web/src/styles.css`, `web/src/styles/system2030.css`, `web/src/components/{Nav.tsx,FranchiseRow.css,PosterCard.css,LiveMatchHero.css,Reviews.css}`, `web/src/screens/iptv/{LiveTv.tsx,ChannelPrune.tsx,iptv.css,gameCentre.css}`, `web/src/lib/router.ts`, and unit tests under `web/test/`.
- **Out of scope:** Android native Kotlin/Java (`web/android/`), Android TV Compose app, Palawan backend, `phonefix2030` (`b6ccfac0`), any redesign of desktop layout or System 2030 palette/typography.

### Validation

1. **Automated unit & build checks:**
   - `cd /home/ricki28/wholphin-wt-web/web && npm test` (including `touchTargets.test.ts` and new cascade/motion assertions).
   - `cd /home/ricki28/wholphin-wt-web/web && npm run build` (clean TypeScript + Vite production bundle).
2. **Mobile viewport verification (Pixel 8 Pro 412 × 915 CSS px, `env(safe-area-inset-top)` / `env(safe-area-inset-bottom)` simulated):**
   - Computed `--night === #08080a`, `--tile === #111114`, `--warm === #e8b838`, `--pad === 18px`, `--tabbar-h === 62px`.
   - `.nav` top clearance >= status bar inset; `.live-tabs` / `.sub-tabs` sits cleanly below `.nav` with `min-height >= 44px`; `.tabbar` total height = `62px + safe-b` with all 5 tab links unclipped (`>= 50px`); `.cs-sheet` bottom padding clears gesture bar; `.cs-close` hit area `>= 44 × 44px`.
   - Computed `getComputedStyle(document.body, "::before").display === "none"` at `412px` width; `.btn` `backdropFilter === "none"`.
   - Scroll Live TV channel list, Home carousels, and Sport/Fixtures at 120 Hz on Pixel 8 Pro (or Chrome DevTools Performance trace with 4× CPU throttle): 0 layout thrashing warnings in `router.ts`, 0 `top` mutations during virtual list scroll, 0 stuck `:hover` scale on tap.
3. **Cross-engine review & CI:** Fresh-context Claude review until `VERDICT: PASS` (0 P0/P1/P2) and green GitHub Actions CI before any Phone APK build/ship.

### Stop conditions

- Stop and confirm before changing any desktop (`> 767px`) spacing, typography, or glass blur behavior if a rule cannot be cleanly scoped inside `@media (max-width: 767px), (pointer: coarse)`.
- Stop if any test in `web/test/touchTargets.test.ts` expects `58px` `--tabbar-h` or `16px` `--pad` literally — reconcile test contract with `tokens.css` first rather than silently weakening assertions.
- Do not touch `web/android/` or `phonefix2030` (`b6ccfac0`).

### Design documentation

- `web/src/styles/tokens.css` remains the canonical System 2030 token source; once `styles.css:9-20` duplicate `:root` declarations are removed, the header comment in `tokens.css:4-6` becomes strictly true at runtime.

### Estimated Effort

~1 focused PR (~1.5–2 hours total: ~45 min CSS cascade/safe-area/motion fixes, ~30 min TS scroll/virtualization/batching fixes, ~30 min unit tests + Playwright mobile viewport check + Claude cross-engine review).
