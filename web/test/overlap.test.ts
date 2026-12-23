// Text on top of text: the player's title under its own buttons, and the phone guide's quality badge over the programme.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const src = (p: string) => readFileSync(new URL(`../src/${p}`, import.meta.url), "utf8");

test("the player's title keeps clear of the buttons at the top right", () => {
  const css = src("styles.css");
  assert.match(css, /\.player:has\(> \.player-track-trigger\) \.player-top \{\s*padding-right: calc\(var\(--pad\) \+ 310px\)/);
  assert.match(css, /max-width: 560px\) \{\s*\.player:has\(> \.player-track-trigger\) \.player-top \{\s*flex-wrap: wrap/);
});

test("the phone guide names each channel and draws no quality badge in its narrow column", () => {
  const tsx = src("screens/iptv/LiveTv.tsx");
  assert.match(tsx, /\{phone && <span className="livetv-chan-small">\{plainName\(ch\.name\)\}<\/span>\}/);
  assert.doesNotMatch(tsx, /\{phone && ch\.quality/);
});

test("the count on the selected guide group takes the chip's own dark text", () => {
  assert.match(src("screens/iptv/iptv.css"), /\.chip\.on \.livetv-count \{\s*color: inherit/);
});
