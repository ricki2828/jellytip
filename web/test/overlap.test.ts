// Text on top of text: the player's title under its own buttons, and the phone guide's quality badge over the programme.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { plainName } from "../src/lib/channelName.ts";

const src = (p: string) => readFileSync(new URL(`../src/${p}`, import.meta.url), "utf8");

test("the player's title keeps clear of the Audio & subtitles button at the top right", () => {
  const css = src("styles.css");
  assert.match(css, /\.player:has\(> \.player-track-trigger\) \.player-top \{\s*padding-right: calc\(var\(--pad\) \+ 165px\)/);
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

test("only a country in front is taken off a channel's name", () => {
  for (const [a, b] of [["UK: Channel One", "Channel One"], ["NZ | Channel Two", "Channel Two"], ["ABC - One", "ABC - One"], ["TV-3", "TV-3"], ["ABC", "ABC"], ["UK:", "UK:"], ["Channel One", "Channel One"]]) assert.equal(plainName(a), b, a);
});

test("TrackMenu does not render the removed caption-replay button", () => {
  const tsx = src("components/TrackMenu.tsx");
  assert.doesNotMatch(tsx, /What did they say\?|track-replay/);
});

test("Ways to watch on a phone: the button keeps the width of its label, long text beside it wraps", () => {
  const css = src("components/WaysToWatch.css");
  assert.match(css, /\.way \.btn \{ flex: none; \}/);
  assert.match(css, /\.way-text \{[^}]*min-width: 0;[^}]*overflow-wrap: anywhere/);
});
