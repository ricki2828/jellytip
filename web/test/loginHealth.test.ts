import { test } from "node:test";
import assert from "node:assert/strict";
import { cardText, dayOf, expiringText, homeText, isBlocking, parseDismissal, parseLogin, settingsText, showHomeLine, stopsAutoRetry } from "../src/lib/loginHealth.ts";

const L = (state: string, daysLeft: number | null = null) => parseLogin({ state, daysLeft, expiresAt: null, checkedAt: 1, message: "host line.example failed" });

test("absent or unreadable field shows nothing", () => {
  for (const v of [undefined, null, 5, "x", {}, { state: "weird" }]) assert.equal(parseLogin(v), null);
  assert.equal(homeText(null), null);
  assert.equal(isBlocking(null), false);
  assert.equal(stopsAutoRetry(null), false);
});

test("expiring wording: N days, 1 day, less than a day", () => {
  assert.equal(expiringText(5), "Your IPTV login expires in 5 days.");
  assert.equal(expiringText(1), "Your IPTV login expires in 1 day.");
  assert.equal(expiringText(0), "Your IPTV login expires in less than a day.");
  assert.equal(expiringText(null), "Your IPTV login expires in less than a day.");
});

test("cards: expired, refused, down; exact sentences, never the server's message or a host", () => {
  assert.equal(cardText(L("expired")!).message, "Your IPTV login has expired. Live TV and IPTV films are off until it is renewed.");
  assert.equal(cardText(L("refused")!).message, "Your IPTV login was refused. Live TV and IPTV films are off until it is fixed.");
  assert.equal(cardText(L("down")!).message, "The IPTV provider isn't answering right now.");
  for (const s of ["expired", "refused", "down", "expiring", "ok", "unknown"]) assert.ok(!/line\.example/.test(settingsText(L(s, 3))));
});

test("blocking states and the no-auto-retry rule", () => {
  assert.deepEqual(["ok", "expiring", "expired", "refused", "down", "unknown"].map((s) => isBlocking(L(s))), [false, false, true, true, true, false]);
  assert.deepEqual(["ok", "expiring", "expired", "refused", "down", "unknown"].map((s) => stopsAutoRetry(L(s))), [false, false, true, true, false, false]);
});

test("Home shows only the expiring line; Settings says 'Not checked yet' when unknown or absent", () => {
  assert.equal(homeText(L("expiring", 5)), "Your IPTV login expires in 5 days.");
  for (const s of ["ok", "expired", "refused", "down", "unknown"]) assert.equal(homeText(L(s)), null);
  assert.equal(settingsText(null), "Not checked yet");
  assert.equal(settingsText(L("unknown")), "Not checked yet");
  assert.equal(settingsText(L("ok")), "Your IPTV login is working.");
  assert.equal(settingsText(L("expiring", 2)), "Your IPTV login expires in 2 days.");
});

test("Home line: dismissed for the rest of the day per state, back tomorrow or on another state", () => {
  const now = new Date(2026, 11, 2, 10).getTime();
  const tomorrow = new Date(2026, 11, 3, 8).getTime();
  const l = L("expiring", 5);
  assert.equal(showHomeLine(l, null, now), true);
  const d = { state: "expiring" as const, day: dayOf(now) };
  assert.equal(showHomeLine(l, d, now), false);
  assert.equal(showHomeLine(l, d, tomorrow), true);
  assert.equal(showHomeLine(L("expired"), null, now), false);
  assert.deepEqual(parseDismissal(JSON.stringify(d)), d);
  assert.equal(parseDismissal("nope"), null);
  assert.equal(dayOf(now), "2026-12-02");
});
