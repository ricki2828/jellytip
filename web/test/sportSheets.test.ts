import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { applyReveal, parseLive } from "../src/lib/liveStats.ts";
import {
  boxColWidth, boxScoreAtStatus, boxTabIndex, boxTabs, fullTabIndex, fullTabLabel, parseBoxScore, parseFullCard, releasedBoxScore, releasedFullCard, sheetFor, sheetKind, stepTab,
} from "../src/lib/sportSheets.ts";
// Provider names/ids are assembled from pieces so this file never carries them (the release secret scan greps the history).
const BANNED = new RegExp(["origin" + "etv", "11dd" + "6d87", "55cc" + "dd83", "token", "api_key", "password", "http://"].map((x) => x.replace(/[/.]/g, "\\$&")).join("|"), "i");

const fx = (n: string) => JSON.parse(readFileSync(new URL(`./fixtures/${n}.json`, import.meta.url), "utf8"));
const cricket = fx("cricket-fullcard-live");
const nfl = fx("box-nfl-live");
const nba = fx("box-nba-live");

test("fixtures carry no provider hosts, tokens or http urls", () => {
  for (const n of ["cricket-fullcard-live", "box-nfl-live", "box-nba-live"]) {
    const t = readFileSync(new URL(`./fixtures/${n}.json`, import.meta.url), "utf8");
    assert.doesNotMatch(t, BANNED, n);
  }
});

test("full card: innings newest first, labels, current flag", () => {
  const fc = parseFullCard(cricket.fullCard)!;
  assert.deepEqual(fc.innings.map((i) => i.n), [3, 2, 1]);
  const cur = fc.innings[0];
  assert.equal(cur.title, "Home XI 2nd innings");
  assert.equal(cur.score, "198/2");
  assert.equal(cur.overs, "60.3");
  assert.equal(cur.current, true);
  assert.equal(cur.result, null);
  assert.equal(fc.innings[1].result, "all out");
  assert.equal(fc.innings[1].score, "417");
  assert.equal(fullTabLabel(cur), "HOM 198/2");
});

test("full card: batting, bowling, extras, fall of wickets", () => {
  const fc = parseFullCard(cricket.fullCard)!;
  const cur = fc.innings[0];
  assert.equal(cur.batting.length, 4);
  const b = cur.batting[1];
  assert.equal(b.name, "Player H2");
  assert.equal(b.out, "not out");
  assert.equal(b.atCrease, true);
  assert.deepEqual([b.runs, b.balls, b.fours, b.sixes, b.sr], ["112", "171", "15", "0", "65.5"]);
  assert.equal(cur.batting[0].atCrease, false);
  assert.equal(cur.batting[0].out, "b A7");
  assert.equal(cur.extras, "10 (b 5, lb 3, w 1, nb 1)");
  assert.equal(cur.didNotBat.length, 7);
  assert.deepEqual(cur.fow.map((f) => f.wicket), [1, 2]);
  assert.equal(cur.fow[0].runs, "128");
  assert.equal(cur.fow[0].overs, "40.2");
  const o = cur.bowling.find((x) => x.name === "Player A8")!;
  assert.deepEqual([o.overs, o.maidens, o.runs, o.wickets, o.econ], ["10.0", "1", "37", "0", "3.70"]);
  assert.equal(fc.innings[1].batting.length, 11);
  assert.equal(fc.innings[1].fow.length, 10);
});

test("full card: absent, empty or null means no card", () => {
  assert.equal(parseFullCard(undefined), null);
  assert.equal(parseFullCard(null), null);
  assert.equal(parseFullCard({ innings: [] }), null);
  assert.equal(parseLive({ ...cricket, fullCard: undefined })?.fullCard, null);
  assert.ok(parseLive({ ...cricket, fullCard: undefined })?.scorecard);
});

test("full card: a partial innings parses without crashing", () => {
  const i = parseFullCard({ innings: [{ n: 1, runs: 20, wickets: 1, batting: [{ name: "A", out: "not out" }, { out: "no name" }] }] })!.innings[0];
  assert.equal(i.title, "Innings 1");
  assert.equal(i.score, "20/1");
  assert.equal(i.batting.length, 1);
  assert.equal(i.extras, null);
  assert.ok(!i.bowling.length && !i.fow.length && !i.didNotBat.length);
});

test("full card: rates are fixed to 1 / 2 places", () => {
  const i = parseFullCard({ innings: [{ n: 1, batting: [{ name: "A", out: "not out", sr: 50 }, { name: "B", out: "b X", sr: 33.333 }], bowling: [{ name: "C", econ: 4.1 }, { name: "D", econ: "x" }] }] })!.innings[0];
  assert.deepEqual(i.batting.map((b) => b.sr), ["50.0", "33.3"]);
  assert.deepEqual(i.bowling.map((b) => b.econ), ["4.10", null]);
});

test("full card: released only with the summary scorecard, held overs do not hide it", () => {
  const d = parseLive(cricket)!;
  assert.equal(releasedFullCard(d.fullCard, d.scorecard), d.fullCard);
  assert.equal(releasedFullCard(d.fullCard, null), null);
  assert.equal(releasedFullCard(null, d.scorecard), null);
  // snapshot not released yet: no summary card, so no full card; a held over keeps both
  assert.equal(applyReveal(d, () => false).fullCard, null);
  const held = applyReveal(d, (at) => typeof at !== "number" || at === d.updatedAt);
  assert.ok(held.scorecard);
  assert.equal(held.fullCard, d.fullCard);
});

test("full card: the selected tab follows the innings number", () => {
  const fc = parseFullCard(cricket.fullCard)!;
  assert.equal(fullTabIndex(fc, 2), 1);
  assert.equal(fullTabIndex(fc, null), 0);
  assert.equal(fullTabIndex(fc, 99), 0);
  const grown = { innings: [{ ...fc.innings[0], n: 4 }, ...fc.innings] };
  assert.equal(fullTabIndex(grown, 2), 2);
});

test("tab step stops at the ends", () => {
  assert.equal(stepTab(0, 1, 3), 1);
  assert.equal(stepTab(0, -1, 3), 0);
  assert.equal(stepTab(2, 1, 3), 2);
  assert.equal(stepTab(0, 1, 0), 0);
});

test("box score NFL: compare rows and sections", () => {
  const b = parseBoxScore(nfl.boxScore)!;
  assert.equal(b.kind, "nfl");
  assert.deepEqual(b.teams.map((t) => t.side), ["away", "home"]);
  const tot = b.compare.find((c) => c.label === "Total yards")!;
  assert.equal(tot.home, "416");
  assert.equal(tot.away, "369");
  assert.equal(b.compare.find((c) => c.label === "Possession")!.home, "35:01");
  assert.deepEqual(b.teams[0].sections.map((s) => s.title), ["Passing", "Rushing", "Receiving", "Defense", "Kicking", "Punting"]);
  const pass = b.teams[0].sections[0];
  assert.deepEqual(pass.labels, ["C/ATT", "YDS", "AVG", "TD", "INT", "SACKS", "QBR", "RTG"]);
  assert.equal(pass.rows[0].stats[0], "21/31");
  assert.ok(b.teams.every((t) => t.sections.every((s) => s.rows.every((r) => r.stats.length === s.labels.length))));
});

test("box score basketball: tables, totals, did-not-play", () => {
  const b = parseBoxScore(nba.boxScore)!;
  assert.equal(b.kind, "basketball");
  assert.equal(b.compare.length, 0);
  const a = b.teams[0];
  assert.deepEqual(a.sections.map((s) => s.title), ["Starters", "Bench"]);
  assert.deepEqual(a.sections[0].labels, ["MIN", "PTS", "REB", "AST", "STL", "BLK", "FG", "3PT", "FT", "+/-"]);
  const r = a.sections[0].rows[0];
  assert.equal(r.pos, "F");
  assert.deepEqual(r.stats, ["36", "32", "14", "4", "2", "1", "11-18", "0-1", "10-13", "+4"]);
  const tot = a.sections.at(-1)!.rows.at(-1)!;
  assert.equal(tot.total, true);
  assert.equal(tot.stats[1], "104");
  assert.equal(a.dnp.length, 4);
});

test("box score tabs: Team stats then teams (NFL), teams only (basketball)", () => {
  assert.deepEqual(boxTabs(parseBoxScore(nfl.boxScore)!).map((t) => t.key), ["compare", "away", "home"]);
  assert.deepEqual(boxTabs(parseBoxScore(nfl.boxScore)!).map((t) => t.label), ["Team stats", "AWY", "HOM"]);
  assert.deepEqual(boxTabs(parseBoxScore(nba.boxScore)!).map((t) => t.key), ["away", "home"]);
});

test("box score: absent, empty, wrong kind and partial", () => {
  assert.equal(parseBoxScore(null), null);
  assert.equal(parseBoxScore({ kind: "basketball", teams: [] }), null);
  assert.equal(parseBoxScore({ kind: "cricket", teams: [{ team: "home", sections: [{ title: "x", labels: ["A"], rows: [{ name: "p", stats: ["1"] }] }] }] }), null);
  const b = parseBoxScore({ kind: "nfl", teams: [{ team: "home", sections: [{ title: "Rushing", labels: ["CAR", "YDS"], rows: [{ name: "A", stats: ["10"] }, { stats: ["1", "2"] }] }, { title: "Empty", labels: ["X"], rows: [] }] }, { team: "nope", sections: [] }] })!;
  assert.equal(b.teams.length, 1);
  assert.equal(b.teams[0].sections.length, 1);
  assert.deepEqual(b.teams[0].sections[0].rows[0].stats, ["10"]);
  assert.equal(boxTabs(b).length, 1);
  assert.equal(boxTabs(b)[0].label, "home");
  assert.equal(b.compare.length, 0);
});

test("box score: released with the snapshot, never in replay or a spoiler notice", () => {
  const b = parseBoxScore(nba.boxScore);
  assert.equal(releasedBoxScore(b, false, false), b);
  assert.equal(releasedBoxScore(b, true, false), null);
  assert.equal(releasedBoxScore(b, false, true), null);
  assert.equal(releasedBoxScore(null, false, false), null);
  const d = parseLive(nba)!;
  assert.ok(d.boxScore);
  assert.equal(applyReveal(d, () => false).boxScore, null);
  assert.equal(applyReveal(d, () => true).boxScore, d.boxScore);
});

test("box score: dropped at full time (status post), kept in play", () => {
  const b = parseBoxScore(nba.boxScore);
  assert.equal(boxScoreAtStatus(b, "post"), null);
  assert.equal(boxScoreAtStatus(b, "in"), b);
  assert.equal(parseLive({ ...nba, status: "post" })?.boxScore, null);
  assert.ok(parseLive({ ...nba, status: "in" })?.boxScore);
});

test("box score: selected tab follows the key", () => {
  const b = parseBoxScore(nfl.boxScore)!;
  assert.equal(boxTabIndex(b, "home"), 2);
  assert.equal(boxTabIndex(b, null), 0);
  assert.equal(boxTabIndex(b, "gone"), 0);
  assert.equal(boxTabIndex(null, "home"), 0);
  assert.equal(boxTabIndex({ ...b, compare: [] }, "home"), 1);
});

test("box column width follows the longest cell", () => {
  assert.equal(boxColWidth("PTS", ["32", "7"]), 46);
  assert.equal(boxColWidth("FG", ["11-18", "6-16"]), 62);
  assert.equal(boxColWidth("SACKS", ["5", "1"]), 62);
  assert.equal(boxColWidth("AVG", ["10.7", "4.6"]), 54);
  assert.equal(boxColWidth("TIME", ["24:59:00"]), 72);
  assert.ok(boxColWidth("C/ATT", ["21/31"]) >= boxColWidth("YDS", ["331"]));
});

test("sheet kind: cricket wins over box; none when neither", () => {
  const card = parseFullCard(cricket.fullCard);
  const box = parseBoxScore(nba.boxScore);
  assert.equal(sheetKind(null, null), "none");
  assert.equal(sheetKind(null, box), "box");
  assert.equal(sheetKind(card, null), "cricket");
  assert.equal(sheetKind(card, box), "cricket");
});

test("sheetFor: nothing in a replay, box gone at full time, card needs the summary", () => {
  const c = parseLive(cricket)!;
  assert.equal(sheetFor(c, false).kind, "cricket");
  assert.equal(sheetFor(c, true).kind, "none");
  assert.equal(sheetFor({ ...c, scorecard: null }, false).kind, "none");
  const n = parseLive(nba)!;
  assert.equal(sheetFor(n, false).kind, "box");
  assert.equal(sheetFor(n, true).kind, "none");
  assert.equal(sheetFor({ ...n, status: "post" }, false).kind, "none");
});

import { markSportSheetOpen, sheetScrollStep, sportSheetIsOpen, sportSheetSubscribe } from "../src/lib/sportSheetOpen.ts";

test("sheet-open store: counts sheets, notifies, closes once", () => {
  let n = 0;
  const off = sportSheetSubscribe(() => n++);
  assert.equal(sportSheetIsOpen(), false);
  const a = markSportSheetOpen();
  const b = markSportSheetOpen();
  assert.equal(sportSheetIsOpen(), true);
  a();
  a(); // closing twice must not close the other
  assert.equal(sportSheetIsOpen(), true);
  b();
  assert.equal(sportSheetIsOpen(), false);
  assert.equal(n, 4);
  off();
});

test("Up / Down page step: 80% of the body, never under 260 px", () => {
  assert.equal(sheetScrollStep(1000), 800);
  assert.equal(sheetScrollStep(200), 260);
});

test("sheetFor: behind the live edge (replay flag) hides the sheet at once", () => {
  const n = parseLive(nba)!;
  assert.equal(sheetFor(n, false).kind, "box");
  assert.equal(sheetFor(n, true).kind, "none");
});
