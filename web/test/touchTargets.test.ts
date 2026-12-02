// Phone touch targets (UI 2): the CSS keeps its 44 px rules. Real hit areas are measured in the browser harness
// (every tappable control on every screen at 390 px); this guards the rules themselves from being dropped.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const css = readFileSync(new URL("../src/styles.css", import.meta.url), "utf8");

/** The body of the LAST `@media (max-width: 760px) {` block (brace-matched). */
function phoneBlock(): string {
  const at = css.lastIndexOf("@media (max-width: 760px) {");
  assert.ok(at >= 0, "phone touch-target media block missing");
  let depth = 0;
  for (let i = css.indexOf("{", at); i < css.length; i++) {
    if (css[i] === "{") depth++;
    else if (css[i] === "}" && --depth === 0) return css.slice(at, i + 1);
  }
  throw new Error("unterminated phone block");
}

test("text buttons and chips are at least 44 px tall on phones", () => {
  const b = phoneBlock();
  assert.match(b, /\.btn,\s*\.btn\.small,\s*\.chip\s*\{[^}]*min-height:\s*44px/);
  assert.match(b, /\.btn,\s*\.btn\.small,\s*\.chip\s*\{[^}]*min-width:\s*44px/);
});

test("info-fab keeps its card-corner position (the hit-area rule must not make it relative)", () => {
  const b = phoneBlock();
  assert.match(b, /\.info-btn:not\(\.info-fab\)\s*\{[^}]*position:\s*relative/);
  assert.ok(!/\.info-btn\s*\{[^}]*position/.test(b));
});

test("icon-only controls get an invisible 44 px hit area, not a bigger icon", () => {
  const b = phoneBlock();
  for (const sel of [".nav-logo", ".continue-more", ".info-btn", ".sheet-x"]) assert.ok(b.includes(`${sel}::after`), sel);
  assert.match(b, /::after\s*\{[^}]*content:\s*""[^}]*position:\s*absolute[^}]*inset:/);
});

test("the seek slider keeps a 44 px touch height without moving the layout", () => {
  assert.match(phoneBlock(), /\.seek\s*\{[^}]*height:\s*44px[^}]*margin:\s*-4px 0/);
  assert.match(phoneBlock(), /\.seek-tick\s*\{[^}]*top:\s*19px/);
});

test("the rules sit behind the phone width only (TV and desktop unchanged)", () => {
  assert.ok(!/@media\s*\(hover:\s*none\)[^{]*\{[^}]*min-height:\s*44px/.test(phoneBlock()));
});
