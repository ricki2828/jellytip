import { test } from "node:test";
import assert from "node:assert/strict";
import { createLoginStore, cardText, dayOf, expiringText, homeText, isBlocking, parseDismissal, parseLogin, settingsText, showHomeLine, staleKeys, stopsAutoRetry } from "../src/lib/loginHealth.ts";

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

test("stale dismissal keys: other days and unreadable ones go, today's stay", () => {
  const e: [string, string | null][] = [
    ["a", JSON.stringify({ state: "expired", day: "2026-12-01" })],
    ["b", JSON.stringify({ state: "expired", day: "2026-12-02" })],
    ["c", "junk"],
    ["d", null],
  ];
  assert.deepEqual(staleKeys(e, "2026-12-02"), ["a", "c", "d"]);
});

test("dayOf is the LOCAL day: late evening local time stays on its own date", () => {
  const d = new Date(2026, 11, 2, 23, 30);
  assert.equal(dayOf(d.getTime()), "2026-12-02");
});

// ---- the store: who asked, who reads ----
const mem = () => {
  const m = new Map<string, string>();
  return { m, getItem: (k: string) => m.get(k) ?? null, setItem: (k: string, v: string) => void m.set(k, v), removeItem: (k: string) => void m.delete(k), key: (i: number) => [...m.keys()][i] ?? null, get length() { return m.size; } };
};
const expired = { state: "expired", daysLeft: null, expiresAt: null, checkedAt: 1, message: "x" };
const mk = () => {
  const ls = mem();
  const who = { id: "A" };
  const st = createLoginStore({ uid: () => who.id, storage: ls, now: () => Date.now() });
  return { ls, who, st };
};

test("an answer that arrives after a person switch is dropped, not filed under the new person", () => {
  const { who, st } = mk();
  st.note(expired, "A");
  assert.equal(st.now()?.state, "expired");
  who.id = "B";
  assert.equal(st.now(), null); // A's cached state is not B's
  st.note(expired, "A"); // A's request answered late
  assert.equal(st.now(), null);
  st.note({ ...expired, state: "refused" }, "B");
  assert.equal(st.now()?.state, "refused");
});

test("the player reads only the signed-in person's own state", () => {
  const { who, st } = mk();
  st.note(expired, "A");
  who.id = "B";
  assert.equal(isBlocking(st.now()), false); // the failure screen keeps its own words
  assert.equal(stopsAutoRetry(st.now()), false);
});

test("dismissal is keyed by user id (not token), local day, and old entries are pruned on write", () => {
  const { ls, who, st } = mk();
  ls.setItem("jellytip.loginwarn.old", JSON.stringify({ state: "expired", day: "2020-01-01" }));
  ls.setItem("jellytip.loginwarn.other", JSON.stringify({ state: "expired", day: dayOf(Date.now()) }));
  st.dismiss("expired");
  assert.equal(ls.getItem("jellytip.loginwarn.old"), null);
  assert.ok(ls.getItem("jellytip.loginwarn.other")); // today's, another person: kept
  assert.ok(ls.getItem("jellytip.loginwarn.A"));
  assert.equal(st.readDismissal()?.day, dayOf(Date.now()));
  who.id = "B";
  assert.equal(st.readDismissal(), null);
  who.id = "";
  st.dismiss("expired"); // nobody signed in: nothing written
  assert.equal(ls.getItem("jellytip.loginwarn."), null);
});
