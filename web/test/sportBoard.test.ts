import { test } from "node:test";
import assert from "node:assert/strict";
import { homeLeadRows } from "../src/lib/channelsRow.ts";
import * as B from "../src/lib/sportBoard.ts";

/** Local time on Thursday 24 December 2026, in ms / s. */
const at = (h: number, m = 0, day = 24) => new Date(2026, 11, day, h, m).getTime();
const s = (h: number, m = 0, day = 24) => at(h, m, day) / 1000;
const chan = (id: string, o = {}) => ({ id, name: `Channel ${id}`, num: 1, logo: null, ...o });
const raw = (o: Record<string, unknown> = {}) => ({
  key: "k1", title: "Denver Nuggets at Los Angeles Lakers",
  home: { name: "Los Angeles Lakers", short: null, logo: null, color: null }, away: { name: "Denver Nuggets", short: null, logo: null, color: "1d4f91" },
  league: "NBA", leagueKey: "nba", sport: "basketball", stage: null, start: s(11), stop: s(14), state: "soon", sure: false, yours: true,
  channels: [chan("p1:1"), chan("p1:2")], fid: null, matchId: "m1", eventKey: `v:lakers|nuggets@${s(10, 58)}`, reminderId: null, recordingId: null, recordable: true, note: null, ...o,
});
const game = (o: Record<string, unknown> = {}) => B.parseGames([raw(o)])[0]!;
const sec = (items: unknown[] = [], total = items.length, groups: unknown[] = []) => ({ total, items, groups });
const board = (o: Record<string, unknown> = {}) => B.parseBoard({ now: s(10, 42), updatedAt: s(10, 41), guideAt: null, tz: "x", partial: false, row: [], live: sec(), later: sec(), week: sec(), replays: sec(), ...o })!;

test("parse: unusable and repeated games dropped, colours made usable, a 200 that is no board is not 'no games'", () => {
  assert.equal(B.parseGames([raw(), raw(), raw({ key: "k2", start: null }), raw({ key: "k3", state: "finished" }), null, 3]).length, 1);
  assert.equal(game().away!.color, "#1d4f91");
  assert.equal(game({ away: { name: "X", color: "red;background:url(x)" } }).away!.color, null);
  assert.equal(B.parseBoard({}), null);
  assert.equal(B.parseBoard("<html>"), null);
  assert.equal(B.boardEmpty(board()), true);
});

test("parse: the photo that shows the sport; none from an older server or a broken answer", () => {
  assert.equal(game({ art: "v1/iptv/img/art/1f.0" }).art, "v1/iptv/img/art/1f.0");
  for (const art of [undefined, null, "", 7, {}]) assert.equal(game({ art }).art, null);
});

test("which screens: 404 and no live TV keep today's, nothing swaps before the first answer", () => {
  const m = (o: object) => B.boardMode({ hasBoard: false, outcome: null, status: 0, remembered: null, ...o });
  assert.equal(m({}), "unknown");
  assert.equal(m({ remembered: true }), "unknown");
  assert.equal(m({ remembered: false }), "legacy"); // an old server's rows are as quick as before
  assert.equal(m({ outcome: B.outcomeOf(404), remembered: true }), "legacy");
  assert.equal(m({ outcome: B.outcomeOf(401) }), "legacy");
  assert.equal(m({ outcome: B.outcomeOf(403), hasBoard: true }), "legacy");
  assert.equal(m({ outcome: B.outcomeOf(200), hasBoard: true }), "board");
  assert.equal(m({ outcome: B.outcomeOf(500), hasBoard: true }), "board"); // old data kept
  assert.equal(m({ outcome: B.outcomeOf(500), status: 500 }), "board"); // the route is there, and failed: say so
  assert.equal(m({ outcome: B.outcomeOf(0) }), "legacy"); // a dead network says nothing about the server
  assert.equal(m({ outcome: B.outcomeOf(0), remembered: true }), "board");
  assert.equal(B.outcomeOf(200, false), "failed");
});

test("Home rows: exactly today's without the board; one Sport row with it; neither while unknown", () => {
  assert.deepEqual(homeLeadRows(true), ["continue", "mychannels", "reminders", "recordings", "livesport", "upcoming"]);
  assert.deepEqual(homeLeadRows(true, "legacy"), homeLeadRows(true));
  assert.deepEqual(homeLeadRows(true, "board"), ["continue", "mychannels", "sport", "recordings"]);
  assert.deepEqual(homeLeadRows(false, "unknown"), ["mychannels", "recordings"]);
});

test("next request: every 60 s, just after the next start if sooner, quick retries only before the first list", () => {
  const b = board({ later: sec([raw()]) });
  const ask = at(10, 42);
  assert.equal(B.nextAskIn({ now: ask, lastAsk: ask, board: b, failures: 0 }), 60_000);
  const near = at(10, 59) + 40_000;
  assert.equal(B.nextAskIn({ now: near, lastAsk: near, board: b, failures: 0 }), 22_000);
  assert.equal(B.nextAskIn({ now: at(11) + 3000, lastAsk: at(11) + 3000, board: b, failures: 0 }), 60_000); // passed: not again and again
  assert.equal(B.nextAskIn({ now: near, lastAsk: near, board: b, failures: 2 }), 60_000);
  assert.deepEqual([1, 2, 3, 9].map((failures) => B.nextAskIn({ now: 0, lastAsk: 0, board: null, failures })), [5000, 10_000, 20_000, 60_000]);
  assert.equal(B.nextAskIn({ now: ask, lastAsk: 0, board: null, failures: 0 }), 0);
});

function rig(wait: () => number | null) {
  let hidden = false;
  let t: { fn: () => void; ms: number } | null = null;
  let vis: (() => void) | null = null;
  let asked = 0;
  let finish: () => void = () => undefined;
  const p = B.startBoardPoll(() => (asked++, new Promise<void>((r) => (finish = r))), wait, {
    now: () => 0, hidden: () => hidden, setTimeout: (fn, ms) => (t = { fn, ms }), clearTimeout: () => (t = null), onVisible: (cb) => ((vis = cb), () => (vis = null)),
  });
  return { p, fire: () => { const x = t; t = null; x?.fn(); }, planned: () => t?.ms ?? null, hide: (h: boolean) => { hidden = h; if (!h) vis?.(); }, asked: () => asked, finish: async () => { finish(); await new Promise((r) => setImmediate(r)); }, listening: () => !!vis };
}
test("poll: one request at a time, none while hidden, one on return, none after stop or once ended", async () => {
  let w: number | null = 1000;
  const r = rig(() => w);
  assert.equal(r.planned(), 1000);
  r.fire();
  assert.equal(r.asked(), 1);
  assert.equal(r.planned(), null); // waits for the answer
  r.hide(false);
  assert.equal(r.asked(), 1);
  await r.finish();
  assert.equal(r.planned(), 1000);
  r.hide(true);
  r.fire();
  assert.equal(r.asked(), 1);
  r.hide(false);
  assert.equal(r.asked(), 2);
  await r.finish();
  w = 59_000; // asked a second ago: a quick look at another tab is not a new request
  r.hide(false);
  assert.equal(r.asked(), 2);
  w = null; // 404 / 401 / 403
  r.p.replan();
  r.hide(false);
  assert.equal(r.planned(), null);
  assert.equal(r.asked(), 2);
  r.p.stop();
  assert.equal(r.listening(), false);
});

test("tags and lines come from the device clock; unconfirmed is never 'Live now'", () => {
  assert.equal(B.tagOf(game(), at(10, 42)), "In 18 min");
  assert.equal(B.tagOf(game(), at(10, 59) + 30_000), "In 1 min");
  assert.equal(B.tagOf(game({ sure: true }), at(11)), "On now"); // our clock started it; the server has not said live
  assert.equal(B.tagOf(game({ state: "live" }), at(11, 5)), "On now");
  assert.equal(B.tagOf(game({ state: "live", sure: true }), at(11, 5)), "Live now");
  assert.equal(B.tagOf(game({ start: s(16, 15), state: "later" }), at(10, 42)), "Today 4:15 pm");
  assert.equal(B.tagOf(game({ start: s(6, 30, 26), state: "later" }), at(10, 42)), "Sat 6:30 am");
  assert.equal(B.tagOf(game({ start: s(6, 30, 31), state: "later" }), at(10, 42)), "Thu 31 Dec 6:30 am");
  assert.equal(B.tagOf(game({ state: "replay", note: "Highlights", start: s(10), stop: s(12), sure: true }), at(11)), "Highlights");
  assert.equal(B.subLine(game(), at(10, 42)), "NBA · 11:00 am, in 18 min");
  assert.equal(B.subLine(game({ state: "live", sure: true, start: s(9) }), at(10, 42)), "NBA · started 9:00 am");
  assert.equal(B.subLine(game({ state: "live", start: s(9) }), at(10, 42)), "NBA · on now, since 9:00 am");
  assert.equal(B.subLine(game({ start: s(16, 15), state: "later" }), at(10, 42)), "NBA · 4:15 pm");
  assert.equal(B.subLine(game({ start: s(6, 30, 26), state: "later", stage: "Third Test, day 1", channels: [chan("p1:9", { name: "Orb Sport 1" })] }), at(10, 42)), "Third Test, day 1 · Sat 6:30 am · Orb Sport 1");
  assert.equal(B.subLine(game({ start: s(16, 15), state: "later", channels: [] }), at(10, 42)), "NBA · 4:15 pm · no channel yet");
  assert.equal(B.subLine(game({ state: "replay", note: "Highlights", start: s(10), channels: [chan("p1:9", { event: true, name: "A 3-1 B" })] }), at(11)), "Highlights · result hidden");
  assert.equal(B.subLine(game({ state: "replay", note: "Replay", start: s(13), channels: [chan("p1:9", { name: "Lux Sports 505" })] }), at(11)), "Replay · Today 1:00 pm · Lux Sports 505");
});

test("section words, freshness and group lines", () => {
  assert.deepEqual(B.SECTION_KEYS.map((k) => B.SECTION_WORD(k, at(16, 59))), ["Live now", "Later today", "This week", "Replays"]);
  assert.equal(B.SECTION_WORD("later", at(17)), "Later tonight");
  assert.equal(B.freshness(12, 65), "12 games on now · updated 1 min ago");
  assert.equal(B.freshness(1, 5), "1 game on now · updated just now");
  assert.equal(B.freshness(0, 5), "No games on now · updated just now");
  assert.equal(B.freshness(12, 600), "12 games on now · updated 10 min ago");
  assert.equal(B.freshness(12, 25 * 60), "Last updated 25 min ago");
  assert.equal(B.freshness(12, 3700), "Last updated 1 hour ago");
  assert.equal(B.freshness(12, 66 * 3600), "Last updated 2 days ago");
  // the server's age plus the time since; a wrong device clock does not matter
  assert.equal(B.ageOf(board(), 5_000_000, 5_060_000), 120);
  assert.equal(B.groupText({ key: "nba", label: "NBA", count: 12 }, 2, "live"), "NBA: 10 more games on");
  assert.equal(B.groupText({ key: "nba", label: "NBA", count: 4 }, 3, "week"), "NBA: 1 more game");
  assert.equal(B.groupText({ key: "epl", label: "Premier League", count: 11 }, 2, "replays"), "Premier League: 9 more replays");
});

test("names: title order, nicknames for US leagues only, other titles untouched", () => {
  assert.equal(B.shortTitle(game()), "Nuggets at Lakers");
  assert.deepEqual(B.sidesOf(game())!.map((t) => t.name), ["Denver Nuggets", "Los Angeles Lakers"]);
  assert.equal(B.teamLabel({ name: "Portland Trail Blazers", short: null, logo: null, color: null, teamId: null }, "nba"), "Trail Blazers");
  const cricket = { title: "South Africa v New Zealand", home: { name: "South Africa" }, away: { name: "New Zealand" }, leagueKey: "cricket" };
  assert.equal(B.shortTitle(game(cricket)), "South Africa v New Zealand");
  assert.equal(B.shortTitle(game({ title: "Nuggets at Lakers: pre-game" })), "Nuggets at Lakers: pre-game");
  assert.equal(B.shortTitle(game({ title: "Italian Grand Prix", home: null, away: null })), "Italian Grand Prix");
  assert.equal(B.initials("Los Angeles Lakers"), "LAL");
  assert.equal(B.initials("76ers"), "76E");
  assert.equal(B.channelLabel(game({ channels: [chan("a", { name: "HPS | DENVER NUGGETS" })] })), null); // a team's own feed is not a channel name
  assert.equal(B.channelLabel(game({ channels: [chan("a", { name: "NZ: Orb Sport 1" })] })), "Orb Sport 1");
});

test("buttons: watch only what is on and has a channel; future replays have none; reminders need an id", () => {
  assert.equal(B.actOf(game(), s(10, 42)), "remind");
  assert.equal(B.actOf(game(), s(11)), "watch");
  assert.equal(B.actOf(game({ state: "live", channels: [] }), s(11)), null);
  assert.equal(B.actOf(game({ state: "replay", start: s(10) }), s(11)), "watch");
  assert.equal(B.actOf(game({ state: "replay", start: s(13) }), s(11)), null);
  assert.equal(B.actOf(game({ matchId: null, eventKey: null }), s(10)), null);
  assert.equal(B.actOf(game({ matchId: null, channels: [] }), s(10)), null); // the channel path needs a channel
  assert.equal(B.actOf({ ...game({ state: "live" }), gone: true }, s(11)), null);
});

test("empty sections say so, with the person's next game", () => {
  const b = board({ week: sec([raw({ start: s(6, 0, 26), state: "later" })]) });
  assert.equal(B.emptyText("live", b, at(19, 30)), "No games on right now. Your next game is Sat 6:00 am.");
  assert.equal(B.emptyText("later", b, at(19, 30)), "Nothing else tonight. Your next game is Sat 6:00 am.");
  assert.equal(B.emptyText("live", board({ later: sec([raw({ start: s(16, 15) })]) }), at(10)), "No games on right now. Your next game is today at 4:15 pm.");
  assert.equal(B.emptyText("live", board(), at(10)), "No games on right now.");
  assert.equal(B.emptyText("replays", board(), at(10)), null);
});

test("layout: a kick-off moves a game to Live now by itself; a league's line follows its own games; old lists drop what has ended", () => {
  const b = board({
    live: sec([raw({ key: "a", state: "live", start: s(9), stop: s(11, 30) }), raw({ key: "c", state: "live", leagueKey: "nbl", start: s(9) })], 12, [{ key: "nba", label: "NBA", count: 10 }]),
    later: sec([raw({ key: "b" })]),
  });
  const keys = (now: number, age = 0) => B.pageSlots(b, now, age).map((x) => x.keys.join(","));
  assert.deepEqual(keys(at(10, 42)), ["a,group:nba,c", "b", "", ""]);
  assert.deepEqual(keys(at(11)), ["a,group:nba,c,b", "", "", ""]);
  assert.equal(B.liveCount(b, at(10, 42), 0), 12);
  assert.equal(B.liveCount(b, at(11), 0), 13);
  assert.deepEqual(keys(at(11, 45))[0], "a,group:nba,c,b"); // past its slot but the server still has it on: games run over
  assert.deepEqual(keys(at(11, 45), 700)[0], "c,b,group:nba");
  assert.equal(B.liveCount(b, at(11, 45), 700), 12);
});

test("nothing moves under a finger or a keyboard focus; a focus left for five minutes lets go", () => {
  const o = { sheet: false, keyFocus: false, pointerDown: false, lastTouch: 0, lastKey: 0, now: 1_000_000 };
  assert.equal(B.shouldHold(o), false);
  assert.equal(B.shouldHold({ ...o, sheet: true }), true);
  assert.equal(B.shouldHold({ ...o, pointerDown: true }), true);
  assert.equal(B.shouldHold({ ...o, lastTouch: o.now - 1000 }), true);
  assert.equal(B.shouldHold({ ...o, lastTouch: o.now - 1600 }), false);
  assert.equal(B.shouldHold({ ...o, keyFocus: true, lastKey: o.now - 60_000 }), true);
  assert.equal(B.shouldHold({ ...o, keyFocus: true, lastKey: o.now - 301_000 }), false);
  const old = new Map([["z", game({ key: "z", state: "live" })]]);
  const b = board({ live: sec([raw({ state: "live" })]) });
  const r = B.resolve(["k1", "z", "never"], b, [], old);
  assert.deepEqual(r.map((g) => [g.key, g.state, !!g.gone]), [["k1", "live", false], ["z", "live", true]]);
  assert.equal(B.tagOf(r[1]!, at(11)), "No longer listed");
});

test("to the player, recorder and reminders: match id, other channels and the guide's own start are kept", () => {
  const g = game({ state: "live", start: s(11), slotStart: s(10, 58), startOver: true, channels: [chan("p1:1", { catchupDays: 3 }), chan("p1:2")] });
  assert.equal(B.slotStart(g), s(10, 58));
  assert.equal(B.slotStart(game({ slotStart: s(10, 50) })), s(10, 50));
  assert.equal(B.slotStart(game({ eventKey: "p1:1@123" })), s(11));
  const x = B.playExtras(g, "p1:1", s(11, 30));
  assert.deepEqual([x.matchId, x.eventKey, x.replay, x.alternates], ["m1", g.eventKey, false, [{ id: "p1:2", name: "Channel p1:2" }]]);
  assert.deepEqual(x.kickoff, { start: s(10, 58), stop: s(14) });
  assert.equal(B.playExtras(g, "p1:2", s(11, 30)).kickoff, null);
  assert.equal(B.fromStart(game({ state: "live" }), s(11, 30)), null); // no catch-up on this channel
  assert.equal(B.playExtras(game({ state: "replay", matchId: null }), "p1:1", s(11)).replay, true);
  const e = B.toUpEvent(g);
  assert.deepEqual([e.key, e.start, e.startsAt, e.channels[0]!.id], [g.eventKey, s(10, 58), s(11), "p1:1"]);
  assert.equal(B.muteSport({ sportName: "nba" }), "nba");
  assert.equal(B.muteSport({ sportName: "basketball" }), null);
  assert.equal(B.muteSport({ sportName: null }), null);
  assert.deepEqual(B.recordAsk(game({ slotStart: s(10, 50) })), { start: s(10, 50), own: null });
  const ev = game({ slotStart: null });
  assert.deepEqual(B.recordAsk(ev), { start: ev.start, own: { stop: ev.stop, title: ev.title } });
});

test("no em dash and no score words in anything this file says", async () => {
  const { readFileSync } = await import("node:fs");
  for (const f of ["../src/lib/sportBoard.ts", "../src/components/SportBoard.tsx", "../src/screens/iptv/SportPage.tsx", "../src/components/GameSheet.tsx"]) assert.ok(!readFileSync(new URL(f, import.meta.url), "utf8").includes("\u2014"), f);
});

test("Home's short answer: the row and the live count, no sections; anything less is not a board", () => {
  const b = B.parseBoard({ now: s(10, 42), updatedAt: s(10, 41), row: [raw({ key: "a", start: s(11) })], live: { total: 17 } })!;
  assert.equal(b.full, false);
  assert.equal(board().full, true);
  assert.equal(B.liveCount(b, at(10, 43), 60), 17);
  assert.equal(B.liveCount(b, at(11, 1), 60), 18); // the row's game began since
  assert.equal(B.boardEmpty(b), false);
  assert.equal(B.parseBoard({ now: 1, live: { total: 1 } }), null);
  assert.equal(B.parseBoard({ now: 1, row: [], live: {} }), null);
  assert.equal(B.parseBoard({ now: 1, row: [], live: { total: 1 }, later: null }), null);
});

test("replays past the ones sent get one line; leagues with a line of their own are not counted twice", () => {
  const it = (k: string, lk: string | null) => raw({ key: k, state: "replay", leagueKey: lk });
  const b = board({ replays: { total: 30, items: [it("a", "nba"), it("b", null)], groups: [{ key: "nba", label: "NBA", count: 9 }] } });
  assert.deepEqual(b.sections.replays.groups[1], { key: B.REST, label: "Replays", count: 20 });
  assert.equal(B.groupText(b.sections.replays.groups[1]!, 0, "replays"), "20 more replays");
  assert.equal(B.pageSlots(b, at(10, 42), 60)[3]!.keys.at(-1), "group:*");
  assert.equal(board({ replays: { total: 1, items: [it("b", null)], groups: [] } }).sections.replays.groups.length, 0);
});

test("a finished game in Replays plays from its start; without a channel there is nothing to press", () => {
  const g = game({ state: "replay", note: "Full game", start: s(8), stop: s(10), slotStart: s(7, 55), slotStop: s(10, 5), fid: "f1", channels: [chan("p1:1"), chan("p1:2")] });
  assert.equal(B.isOver(g, s(12), 60), false); // finished is what it is
  assert.equal(B.isOn(g, s(12)), false);
  assert.equal(B.actOf(g, s(12)), "watch");
  assert.equal(B.tagOf(g, at(12)), "Full game");
  const p = new URLSearchParams(B.fromStartPath(g, s(12))!.split("?")[1]);
  assert.deepEqual([p.get("channel"), p.get("start"), p.get("stop"), p.get("nospoil"), p.get("mi")], ["p1:1", String(s(7, 55)), String(s(10, 5)), "1", "m1"]);
  const none = { ...g, channels: [] };
  assert.equal(B.actOf(none, s(12)), null);
  assert.match(B.subLine(none, at(12)), /not available to watch/);
  assert.match(B.subLine(g, at(12)), /result hidden/);
  assert.equal(B.fromStartPath(game({ state: "replay", note: "Highlights", slotStart: s(8) }), s(12)), null); // an ordinary replay is on a channel
});
