import { test } from "node:test";
import assert from "node:assert/strict";
import { chips, clock, liveAt, nextChange, rowExpired, gameWhen, openTarget, parseTimeline, runtimeText, showRow, S, type Chip } from "../src/lib/tonightTimeline.ts";

const at = (h: number, m: number) => new Date(2026, 11, 2, h, m).toISOString();
const GAME = { kind: "game", title: "Home v Away", startsAt: at(19, 40), endsAtApprox: at(21, 20), channelRef: "1:12345", timeNote: "Guide says 7:40 pm (times can move)", timeSource: "guide", inProgress: false };
const F1 = { kind: "film", itemId: "abc", title: "Example Film", year: 2001, runtimeMin: 112, startsAtSuggested: at(21, 30), endsBy: at(23, 22) };
const F2 = { kind: "film", itemId: "def", title: "<b>Other</b>", year: null, runtimeMin: 90, startsAtSuggested: at(21, 30), endsBy: at(23, 0) };
const ok = (slots: object[], over: object = {}) => parseTimeline(200, { tonight: "2026-12-02", bedtime: "23:00", empty: false, slots, ...over });
const texts = (r: ReturnType<typeof ok>) => (r.kind === "ok" ? chips(r.t).map((c) => c.text) : []);

test("status mapping: 404/501 missing, 503/0 error, 401 signed out, junk error", () => {
  assert.deepEqual(parseTimeline(404, null), { kind: "missing" });
  assert.deepEqual(parseTimeline(501, null), { kind: "missing" });
  assert.deepEqual(parseTimeline(503, { error: "x" }), { kind: "error", status: 503 });
  assert.deepEqual(parseTimeline(0, null), { kind: "error", status: 0 });
  assert.deepEqual(parseTimeline(401, null), { kind: "signedout" });
  assert.deepEqual(parseTimeline(403, null), { kind: "refused", status: 403 });
  assert.deepEqual(parseTimeline(400, { error: "tz" }), { kind: "refused", status: 400 });
  assert.deepEqual(parseTimeline(200, { nope: 1 }), { kind: "error", status: 200 });
});

test("game + two film alternatives: chips in order with 'or' between the films", () => {
  assert.deepEqual(texts(ok([GAME, F1, F2])), [
    "Home v Away · Guide says 7:40 pm (times can move)",
    "Then: Example Film (2001) · 1 h 52 m · ends by 11:22 pm",
    "or",
    "Then: <b>Other</b> · 1 h 30 m · ends by 11:00 pm",
  ]);
});

test("a game in progress says 'On now'; the server's note is shown as given otherwise; no note falls back to the time", () => {
  assert.equal(gameWhen((ok([{ ...GAME, inProgress: true }]) as any).t.games[0]), "On now");
  assert.equal(gameWhen((ok([{ ...GAME, timeNote: "Kick-off 7:45 pm" }]) as any).t.games[0]), "Kick-off 7:45 pm");
  assert.equal(gameWhen((ok([{ ...GAME, timeNote: "" }]) as any).t.games[0]), "at 7:40 pm");
  assert.equal(gameWhen((ok([{ ...GAME, timeNote: "", startsAt: null }]) as any).t.games[0]), null);
  assert.deepEqual(texts(ok([{ ...GAME, inProgress: true }])), ["Home v Away · On now"]);
});

test("films only; games only; unknown keys read defensively (no timeSource, no inProgress)", () => {
  assert.deepEqual(texts(ok([F1])), ["Then: Example Film (2001) · 1 h 52 m · ends by 11:22 pm"]);
  const { timeSource, ...old } = GAME;
  void timeSource;
  assert.deepEqual(texts(ok([old])), ["Home v Away · Guide says 7:40 pm (times can move)"]);
  assert.deepEqual(texts(ok([{ kind: "film", itemId: "x", title: "T" }])), ["Then: T"]);
});

test("rows with no title, an unknown kind, or a film without an id are dropped", () => {
  assert.deepEqual(texts(ok([{ kind: "game" }, { kind: "weird", title: "x" }, { kind: "film", title: "No id" }, F1])), ["Then: Example Film (2001) · 1 h 52 m · ends by 11:22 pm"]);
});

test("empty: true, or no usable slot, shows no row; a failure or missing shows no row", () => {
  assert.equal(showRow(ok([], { empty: true })), false);
  assert.equal(showRow(ok([F1], { empty: true })), false);
  assert.equal(showRow(ok([])), false);
  assert.equal(showRow(ok([F1])), true);
  assert.equal(showRow({ kind: "missing" }), false);
  assert.equal(showRow({ kind: "error", status: 503 }), false);
  assert.equal(showRow(null), false);
});

test("clock and runtime wording", () => {
  assert.equal(clock(new Date(2026, 11, 2, 19, 40).getTime()), "7:40 pm");
  assert.equal(clock(new Date(2026, 11, 2, 0, 5).getTime()), "12:05 am");
  assert.equal(clock(new Date(2026, 11, 2, 12, 0).getTime()), "12:00 pm");
  assert.equal(runtimeText(112), "1 h 52 m");
  assert.equal(runtimeText(120), "2 h");
  assert.equal(runtimeText(45), "45 m");
  assert.equal(S.title, "Tonight");
});

test("tapping: a game opens match info (when named) or Game Centre, never a player; a film opens its page", () => {
  const r = ok([GAME, { ...GAME, matchId: "m1" }, F1]) as any;
  const c: Chip[] = chips(r.t);
  assert.deepEqual(openTarget(c[0]), { kind: "games" });
  assert.deepEqual(openTarget(c[1]), { kind: "matchinfo", id: "m1" });
  assert.deepEqual(openTarget(c[2]), { kind: "item", id: "abc" });
  assert.equal(openTarget({ key: "o", kind: "or", text: "or" }), null);
});

test("server text stays text: titles are never altered", () => {
  assert.ok(texts(ok([F2])).some((t) => t.includes("<b>Other</b>")));
});

test("no browser zone: server note only, no client-computed clock, no 'ends by'", () => {
  const r = ok([GAME, { ...GAME, timeNote: "" }, F1]) as any;
  assert.deepEqual(chips(r.t, false).map((c) => c.text), ["Home v Away · Guide says 7:40 pm (times can move)", "Home v Away", "Then: Example Film (2001) · 1 h 52 m"]);
  assert.equal(gameWhen(r.t.games[1], false), null);
  assert.equal(gameWhen({ ...r.t.games[1], inProgress: true }, false), "On now");
});

// GAME 19:40-21:20 (start + 3 h = 22:40), F1 ends 23:22, F2 ends 23:00
const T = (h: number, m = 0) => new Date(2026, 11, 2, h, m).getTime();
const tl = (slots: object[]) => (ok(slots) as any).t;

test("rowExpired: now > max(endsBy, endsAtApprox, startsAt + 3 h)", () => {
  const t = tl([GAME, F1, F2]);
  assert.equal(rowExpired(T(23, 22), t), false);
  assert.equal(rowExpired(T(23, 23), t), true);
  assert.equal(rowExpired(T(23, 59), tl([GAME])), true); // game alone: 22:40
  assert.equal(rowExpired(T(22, 39), tl([GAME])), false);
  assert.equal(rowExpired(T(22, 41), tl([GAME])), true);
  assert.equal(rowExpired(T(23, 59), tl([{ kind: "film", itemId: "x", title: "T" }])), false); // no times at all: not by time
  // a late endsAtApprox beats start + 3 h
  assert.equal(rowExpired(T(23, 0), tl([{ ...GAME, endsAtApprox: at(23, 30) }])), false);
});

test("liveAt: a chip whose own time passed drops out; the order of the rest is unchanged", () => {
  const t = tl([GAME, F1, F2]);
  assert.deepEqual(chips(liveAt(T(20, 0), t)!).map((c) => c.kind), ["game", "film", "or", "film"]);
  const late = liveAt(T(23, 10), t)!; // game over (22:40), F2 over (23:00)
  assert.deepEqual(late.games, []);
  assert.deepEqual(chips(late).map((c) => c.kind), ["film"]);
  assert.equal(liveAt(T(23, 30), t), null);
  assert.equal(liveAt(T(20, 0), { ...tl([GAME]), empty: true }), null);
});

test("liveAt: a started game reads 'On now' even when the server flag is old; before start it does not", () => {
  const t = tl([GAME, F1]);
  assert.equal(liveAt(T(19, 0), t)!.games[0].inProgress, false);
  assert.equal(liveAt(T(19, 40), t)!.games[0].inProgress, true);
  assert.deepEqual(chips(liveAt(T(20, 30), t)!)[0].text, "Home v Away · On now");
});

test("nextChange: earliest future boundary, strictly something to wait for; null when none", () => {
  const t = tl([GAME, F1, F2]);
  assert.equal(nextChange(T(18, 0), t), T(19, 40)); // game starts
  assert.equal(nextChange(T(19, 41), t), T(22, 40)); // game chip ends
  assert.equal(nextChange(T(22, 41), t), T(23, 0)); // F2 ends
  assert.equal(nextChange(T(23, 1), t), T(23, 22));
  assert.equal(nextChange(T(23, 23), t), null);
  assert.equal(nextChange(T(10, 0), tl([{ kind: "film", itemId: "x", title: "T" }])), null);
});
