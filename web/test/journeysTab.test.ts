// The Journeys tab in Movies: asked again after "none", "not there" and a failure, at most once every few minutes, never flickering.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { ASK_EVERY_MS, createJourneysTab, type Remembered } from "../src/lib/journeysTab.ts";
import { parseHome } from "../src/lib/journeysV1.ts";

const FULL = parseHome({ journeys: [{ id: "cur:a", title: "A" }], rows: { yours: ["cur:a"] }, active: "cur:a" }, "")!;
const EMPTY = parseHome({ journeys: [], rows: {} }, "")!;
type Answer = "full" | "empty" | "missing" | "failed";

function setup() {
  const s = { t: 1_000_000, user: "ana", next: "empty" as Answer, asks: 0, memo: null as (Remembered & { user: string }) | null, seen: [] as boolean[] };
  const tab = createJourneysTab({
    peek: () => (s.memo?.user === s.user ? s.memo : null),
    user: () => s.user,
    now: () => s.t,
    fetch: async () => {
      s.asks++;
      const [answer, user] = [s.next, s.user];
      await Promise.resolve();
      s.seen.push(tab.shown()); // while the answer is on its way
      if (answer === "failed") return { kind: "failed" }; // never remembered (api/journeysV1)
      s.memo = { user, at: s.t, value: answer === "missing" ? null : answer === "full" ? FULL : EMPTY };
      return { kind: answer === "missing" ? "missing" : "ok" };
    },
  });
  return { s, tab };
}

for (const first of ["empty", "missing", "failed"] as Answer[])
  test(`after "${first}": asks again on a later visit, at most once every few minutes`, async () => {
    const { s, tab } = setup();
    s.next = first;
    await tab.opened();
    assert.equal(tab.shown(), first === "failed"); // could not ask: the tab leads to the page with Retry
    s.next = "full";
    s.t += ASK_EVERY_MS - 1;
    await tab.opened();
    assert.equal(s.asks, 1);
    s.t += 1;
    await tab.opened();
    assert.equal(s.asks, 2);
    assert.equal(tab.shown(), true);
    s.t += 20 * 3_600_000;
    await tab.opened();
    assert.equal(s.asks, 2); // it has journeys: nothing more to ask
  });

test("asking again never changes the strip before the answer is in", async () => {
  const { s, tab } = setup();
  for (const [first, during] of [["failed", true], ["missing", false], ["empty", false]] as [Answer, boolean][]) {
    s.next = first;
    s.t += ASK_EVERY_MS;
    await tab.opened();
    s.t += ASK_EVERY_MS;
    await tab.opened();
    assert.equal(s.seen.at(-1), during, first);
  }
});

test("a later answer ends a failure's tab; a failure after an answer changes nothing", async () => {
  const { s, tab } = setup();
  s.next = "failed";
  await tab.opened();
  assert.equal(tab.shown(), true);
  s.memo = { user: "ana", at: s.t, value: null }; // the Journeys page asked: not there
  assert.equal(tab.shown(), false);
  s.t += ASK_EVERY_MS;
  await tab.opened();
  assert.equal(tab.shown(), false);
});

test("two visits while the first answer is on its way ask once; each person is asked for", async () => {
  const { s, tab } = setup();
  s.next = "failed";
  let told = 0;
  tab.onChange(() => told++);
  await Promise.all([tab.opened(), tab.opened()]);
  assert.deepEqual([s.asks, told, tab.shown()], [1, 1, true]);
  s.user = "ben";
  assert.equal(tab.shown(), false);
  await tab.opened();
  assert.equal(s.asks, 2);
});

test("the strip uses it, on every Movies page but Journeys itself", () => {
  const src = readFileSync(new URL("../src/components/WatchTabs.tsx", import.meta.url), "utf8");
  assert.match(src, /page === "Movies" && place\.name !== "journeys"\) void journeysTab\.opened\(\)/);
  assert.match(src, /journeys: journeysTab\.shown\(\)/);
  assert.match(src, /\[page, place\.name\]/);
});
