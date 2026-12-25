// Every episode says how long it is, in one set of words; an unknown length says nothing, never "0 min".
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { episodeLength, iptvEpisodeLength, lengthText, withLength } from "../src/lib/epLength.ts";
import { episodeMeta } from "../src/lib/iptvSeries.ts";
import { parseVodDetail } from "../src/lib/iptvVod.ts";
import { episodeLine, type EpisodeHit } from "../src/lib/searchPage.ts";
import { iptvSeasonRows } from "../src/lib/seasonEpisodes.ts";

const P = "abcdef0123456789";
const T = 600_000_000; // one minute in ticks

test("words: minutes, hours, whole hours, rounding", () => {
  assert.equal(lengthText(42 * 60), "42 min");
  assert.equal(lengthText(41 * 60 + 50), "42 min");
  assert.equal(lengthText(59 * 60 + 40), "1h");
  assert.equal(lengthText(65 * 60), "1h 5m");
});

test("an unknown length is nothing, never 0 min", () => {
  for (const s of [null, undefined, 0, -5, 20, NaN, Infinity]) assert.equal(lengthText(s), null);
  assert.equal(episodeLength({ Type: "Episode" }), null);
  assert.equal(episodeLength({ Type: "Episode", RunTimeTicks: 0 }), null);
  assert.equal(iptvEpisodeLength({ runtime: null, progress: null }), null);
  assert.equal(withLength("S1 E2", null), "S1 E2");
});

test("library: episodes only", () => {
  assert.equal(episodeLength({ Type: "Episode", RunTimeTicks: 42 * T }), "42 min");
  assert.equal(episodeLength({ Type: "Movie", RunTimeTicks: 42 * T }), null);
});

const detail = (runtime: unknown, progress?: unknown) =>
  parseVodDetail({ id: `${P}:s:9`, kind: "series", source: "iptv", title: "Tidewrack", seasons: [{ season: 1, episodes: [{ id: `${P}:e:1`, episodeId: "1", episode: 1, title: "Slack Tide", runtime, progress }] }] })!.seasons![0]!.episodes[0]!;

test("IPTV: the server's minutes are read as minutes (42 is 42 min, not 1 min)", () => {
  assert.equal(detail(42).runtime, 42 * 60);
  assert.equal(episodeMeta(detail(42)), "42 min");
  assert.equal(episodeMeta(detail(0)), "");
  assert.equal(episodeMeta(detail(null)), "");
});

test("IPTV: part watched says the length and the place; without a provider length, the measured one", () => {
  const at = { position: 900, duration: 2530, played: false };
  assert.equal(episodeMeta(detail(42, at)), "42 min  ·  15m in");
  assert.equal(episodeMeta(detail(null, at)), "42 min  ·  15m in");
});

test("a season row for an IPTV-only episode carries the length", () => {
  assert.equal(iptvSeasonRows([detail(42)])[0]!.iptv!.length, "42 min");
  assert.equal(iptvSeasonRows([detail(null)])[0]!.iptv!.length, null);
});

test("search: under an episode", () => {
  const ep: EpisodeHit = { source: "iptv", showId: `${P}:s:9`, title: "Slack Tide", show: "Tidewrack", season: 1, episode: 1, poster: null, length: "42 min" };
  assert.equal(episodeLine(ep), "S1 E1 · 42 min · Tidewrack");
  assert.equal(episodeLine({ ...ep, length: null }), "S1 E1 · Tidewrack");
});

// The places are screens (no DOM here): each must go through the shared rule
test("every screen that draws an episode uses the shared length", () => {
  const src = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
  for (const f of ["components/Card.tsx", "components/TitleBlock.tsx", "components/EpisodePlaceholder.tsx", "screens/Details.tsx", "screens/Downloads.tsx", "screens/Manage.tsx", "screens/Player.tsx", "lib/continueRow.ts", "lib/tonight.ts", "lib/playerNext.ts", "lib/searchPage.ts"])
    assert.match(src(f), /episodeLength\(|iptvEpisodeLength\(|lengthText\(/, f);
  // Drawn, not only read out
  assert.match(src("components/Card.tsx"), /className=\{`card-len[^>]*>\{length\}</);
  // The channel player's own "Up next" too
  assert.match(src("screens/Player.tsx"), /withLength\(`Up next · \$\{next\.Name\}`, episodeLength\(next\)\)/);
});
