// Play and the season links: what they look up must not open once the person has moved on.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { OPEN_MS, OpenLater } from "../src/lib/openLater.ts";

const flush = async () => {
  for (let i = 0; i < 10; i++) await Promise.resolve();
};
function later<T>() {
  let ok!: (v: T) => void;
  let no!: (e: Error) => void;
  const p = new Promise<T>((a, b) => ((ok = a), (no = b)));
  return { p, ok, no };
}

test("the address opens when it is known, once", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const went: string[] = [];
  let done = 0;
  const o = new OpenLater((p) => went.push(p));
  const a = later<string>();
  o.open(a.p, "/item/1", () => done++);
  await flush();
  assert.deepEqual([went, done], [[], 0]);
  a.ok("/play/1");
  await flush();
  t.mock.timers.tick(60_000);
  assert.deepEqual([went, done], [["/play/1"], 1]);
});

test("cancelled before the answer (page left, other words): nothing opens, and the button is free again", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const went: string[] = [];
  let done = 0;
  const o = new OpenLater((p) => went.push(p));
  const a = later<string>();
  o.open(a.p, "/item/1", () => done++);
  o.cancel();
  assert.equal(done, 1);
  a.ok("/play/1");
  await flush();
  t.mock.timers.tick(60_000);
  assert.deepEqual([went, done], [[], 1]);
});

test("no answer in time, or a failed one: the fallback opens, and a late answer is ignored", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const went: string[] = [];
  const o = new OpenLater((p) => went.push(p));
  const slow = later<string>();
  o.open(slow.p, "/item/1");
  t.mock.timers.tick(OPEN_MS - 1);
  assert.deepEqual(went, []);
  t.mock.timers.tick(1);
  assert.deepEqual(went, ["/item/1"]);
  slow.ok("/play/1");
  const bad = later<string>();
  o.open(bad.p, "/item/2");
  bad.no(new Error("offline"));
  await flush();
  assert.deepEqual(went, ["/item/1", "/item/2"]);
});

test("another tap replaces the first", async () => {
  const went: string[] = [];
  const o = new OpenLater((p) => went.push(p), 1e6);
  const [a, b] = [later<string>(), later<string>()];
  o.open(a.p, "/item/1");
  o.open(b.p, "/item/2");
  b.ok("/play/2");
  a.ok("/play/1");
  await flush();
  assert.deepEqual(went, ["/play/2"]);
});

test("Search uses it: every lookup goes through the opener, and new words or leaving cancel it", () => {
  const read = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
  const tiles = read("components/SearchTiles.tsx");
  assert.equal((tiles.match(/\.then\(\s*go\s*\)|=> go\(p\)/g) ?? []).length, 0);
  assert.equal((tiles.match(/opener\.open\(/g) ?? []).length, 3);
  assert.match(tiles, /const details = \(\) => \{\s*onOpened\(\);\s*openTitle\(e\);/, "the best match's title honours the season");
  assert.match(read("screens/Search.tsx"), /useEffect\(\(\) => \(\) => opener\.cancel\(\), \[words\]\)/);
});

test("the address changing, or match info opening, drops a waiting Play; not listening any more, it doesn't", async () => {
  const page = new EventTarget();
  for (const why of ["hashchange", "jellytip-match-info"]) {
    const went: string[] = [];
    const o = new OpenLater((p) => went.push(p), 1e6);
    const off = o.dropOn(page, ["hashchange", "jellytip-match-info"]);
    const a = later<string>();
    o.open(a.p, "/item/1");
    page.dispatchEvent(new Event(why));
    a.ok("/play/1");
    await flush();
    assert.deepEqual(went, [], why);
    off();
    const b = later<string>();
    o.open(b.p, "/item/2");
    page.dispatchEvent(new Event(why));
    b.ok("/play/2");
    await flush();
    assert.deepEqual(went, ["/play/2"]);
  }
});

test("Search listens for both, and the reminder sheet cancels as it opens", () => {
  const read = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
  assert.match(read("screens/Search.tsx"), /opener\.dropOn\(window, \["hashchange", MATCH_INFO_EVENT\]\)/);
  assert.match(read("components/MatchInfo.tsx"), /MATCH_INFO_EVENT = "jellytip-match-info"/);
  assert.match(read("components/SearchLive.tsx"), /opener\.cancel\(\);[^\n]*\n\s*onOpened\(\);\n\s*setSheet\(true\)/);
});
