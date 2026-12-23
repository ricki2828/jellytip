// A reminder must be seen: while watching something else, when it was set on another device, and when two fall due together.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { IDLE_POLL_MS, POLL_MS, dueNudges, isWatching, parseReminders, pollEvery } from "../src/lib/reminders.ts";

const NOW = 1_800_000_000;
const rem = (id: string, start: number, ch: string) => ({ id, key: `${ch}@${start}`, title: `Game ${id}`, start, stop: start + 7200, channel: { id: ch, name: ch } });
const src = (p: string) => readFileSync(new URL(`../src/${p}`, import.meta.url), "utf8");

test("an empty list is still asked for, slowly: a first reminder set on the TV or phone turns up", () => {
  assert.equal(pollEvery({ count: 0, asked: true, off: false }), IDLE_POLL_MS);
  assert.equal(pollEvery({ count: 2, asked: true, off: false }), POLL_MS);
  assert.equal(pollEvery({ count: 0, asked: false, off: false }), 0);
  assert.equal(pollEvery({ count: 0, asked: true, off: true }), 0);
  assert.ok(IDLE_POLL_MS < 15 * 60_000, "well inside the 'starts in 15 min' window");
});

test("the channel already playing is not announced, then or later; another game is", () => {
  const items = parseReminders({ items: [rem("a", NOW - 10, "p:1"), rem("b", NOW - 10, "p:2")] });
  const seen = new Set<string>();
  assert.deepEqual(dueNudges(items, seen, NOW, { channel: "p:1", from: null }).map((n) => n.id), ["b"]);
  assert.deepEqual(dueNudges(items, seen, NOW, null), []);
});

test("catch-up of an older programme on the game's channel is not watching the game", () => {
  const [r] = parseReminders({ items: [rem("a", NOW, "p:1")] });
  assert.equal(isWatching(r.event, { channel: "p:1", from: NOW - 5 * 3600 }), false);
  assert.equal(isWatching(r.event, { channel: "p:1", from: NOW }), true);
  assert.equal(isWatching(r.event, { channel: "p:2", from: null }), false);
  assert.equal(dueNudges([r], new Set(), NOW + 60, { channel: "p:1", from: NOW - 5 * 3600 }).length, 1);
});

test("two reminders due together both come out, one after the other", () => {
  const items = parseReminders({ items: [rem("a", NOW + 600, "p:1"), rem("b", NOW + 600, "p:2")] });
  const seen = new Set<string>();
  const one = () => dueNudges(items, seen, NOW, null, 1).map((n) => n.id);
  assert.deepEqual([one(), one(), one()], [["a"], ["b"], []]);
});

test("both web players carry the reminder message, and it follows fullscreen", () => {
  const app = src("App.tsx");
  for (const r of ["iptvplay", "play"]) {
    const part = app.slice(app.indexOf(`if (route.name === "${r}")`));
    assert.match(part.slice(0, part.indexOf("<Suspense")), /!isNative && <ReminderToast/, r);
  }
  assert.match(src("components/Reminders.tsx"), /<OverFullscreen>\s*<div className="remind-toast"/);
  assert.match(src("components/KickoffCard.tsx"), /<OverFullscreen>\s*<div className="remind-toast/);
});
