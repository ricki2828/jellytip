import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { candidates, createOffers, offered, pickStep, playIndex, stepsToLoad, type PickState } from "../src/lib/journeyPick.ts";
import { kicker, parseStep, yourJourneyLine, type JvStep } from "../src/lib/journeysV1.ts";

const step = (n: number, o: Partial<JvStep> = {}): JvStep => ({ ...parseStep({ n, tmdbId: n, title: `Film ${n}`, source: "library", itemId: `a${n}` }, "")!, ...o });
const path = (n: number) => Array.from({ length: n }, (_, i) => step(i + 1));
const st = (o: Partial<PickState> = {}): PickState => ({ pinned: null, recent: [], order: null, ...o });
/** A repeatable 0..1. */
const seeded = (s = 7) => () => ((s = (s * 16807) % 2147483647) - 1) / 2147483646;

test("visit after visit: every film comes up, none again until half of the others were offered", () => {
  const steps = path(12);
  const rnd = seeded();
  let recent: string[] = [];
  const seen: number[] = [];
  for (let v = 0; v < 200; v++) {
    const i = pickStep(steps, st({ recent }), rnd)!;
    assert.ok(!seen.slice(-6).includes(i), `visit ${v}`);
    seen.push(i);
    recent = offered(recent, `tmdb:${i + 1}`, 12);
  }
  assert.equal(new Set(seen).size, 12);
});
test("the pick stays for the visit, whatever the dice say", () => {
  for (const r of [0, 0.5, 0.999]) assert.equal(pickStep(path(9), st({ pinned: "tmdb:4", recent: ["tmdb:4"] }), () => r), 3);
});
test("seen or skipped meanwhile: another one", () => {
  const steps = path(5);
  for (const gone of [{ seen: true }, { skipped: true }, { source: "missing" as const }]) {
    const now = steps.map((s, i) => (i === 3 ? { ...s, ...gone } : s));
    for (const r of [0, 0.3, 0.6, 0.999]) assert.notEqual(pickStep(now, st({ pinned: "tmdb:4" }), () => r), 3);
  }
});
test("a started film goes first, the latest one, also over this visit's pick; not when skipped or seen", () => {
  const steps = path(6);
  steps[1] = step(2, { resume: true, resumeAt: 100 });
  steps[4] = step(5, { resume: true, resumeAt: 200 });
  assert.equal(pickStep(steps, st({ pinned: "tmdb:1" }), () => 0), 4);
  steps[4] = step(5, { resume: true, resumeAt: 200, skipped: true });
  assert.equal(pickStep(steps, st(), () => 0.999), 1);
  steps[1] = step(2, { resume: true, resumeAt: 100, seen: true });
  assert.ok(![1, 4].includes(pickStep(steps, st(), () => 0.3)!));
});
test("his own order is followed, not shuffled", () => {
  const steps = path(4);
  const order = ["tmdb:3", "tmdb:1", "tmdb:4", "tmdb:2"];
  for (const r of [0, 0.999]) assert.equal(pickStep(steps, st({ order, pinned: "tmdb:2" }), () => r), 2);
  steps[2] = step(3, { seen: true });
  assert.equal(pickStep(steps, st({ order }), () => 0.999), 0);
});
test("one left, only skipped ones left, none left", () => {
  const steps = path(3);
  steps[0] = step(1, { seen: true });
  steps[1] = step(2, { source: "gettable" });
  assert.equal(pickStep(steps, st({ recent: ["tmdb:3"] }), () => 0.999), 2);
  steps[2] = step(3, { skipped: true });
  assert.deepEqual(candidates(steps), [2]);
  assert.equal(pickStep(steps, st(), () => 0), 2);
  steps[2] = step(3, { seen: true });
  assert.equal(pickStep(steps, st(), () => 0), null);
});
/** A store in memory, as localStorage keeps it over visits. */
const store = (order: string[] | null = null) => {
  const m = new Map<string, string[]>();
  return { m, recent: (u: string, j: string) => m.get(`${u}|${j}`) ?? [], save: (u: string, j: string, r: string[]) => void m.set(`${u}|${j}`, r), order: () => order };
};
test("one film for the whole visit, another on the next one", () => {
  const s = store();
  const rnd = seeded(3);
  let last = -1;
  for (let v = 0; v < 30; v++) {
    const offer = createOffers(s, rnd); // a page load
    const first = offer("u", "j", path(8));
    for (let n = 0; n < 5; n++) assert.equal(offer("u", "j", path(8)), first);
    assert.notEqual(first, last);
    last = first!;
  }
  assert.ok(s.m.get("u|j")!.length > 4);
});
test("each person and each journey has its own film and its own list", () => {
  const s = store();
  const dice = [0, 0.4, 0.8];
  const offer = createOffers(s, () => dice.shift()!);
  assert.deepEqual([offer("a", "j", path(10)), offer("b", "j", path(10)), offer("a", "k", path(10))], [0, 4, 8]);
  assert.deepEqual([offer("a", "j", path(10)), offer("b", "j", path(10)), offer("a", "k", path(10))], [0, 4, 8]);
  assert.deepEqual([...s.m.values()], [["tmdb:1"], ["tmdb:5"], ["tmdb:9"]]);
});
test("his own order leaves the list of offered films alone", () => {
  const s = store(["tmdb:2", "tmdb:1"]);
  assert.equal(createOffers(s, () => 0.9)("u", "j", path(3)), 1);
  assert.equal(s.m.size, 0);
});
test("seen films take no place among the last offered", () => {
  const steps = path(6).map((x, i) => (i < 2 ? { ...x, seen: true } : x)); // four left: the last two of them stay away
  const recent = ["tmdb:3", "tmdb:4", "tmdb:1", "tmdb:2"];
  for (const r of [0, 0.5, 0.999]) assert.ok(pickStep(steps, st({ recent }), () => r)! >= 4);
});
test("two left: they take turns", () => {
  assert.equal(pickStep(path(2), st({ recent: ["tmdb:1"] }), () => 0), 1);
  assert.equal(pickStep(path(2), st({ recent: ["tmdb:1", "tmdb:2"] }), () => 0.999), 0);
});
test("Play starts the film on the button or none", () => {
  const steps = path(4);
  assert.equal(playIndex(steps, "tmdb:3"), 2);
  steps[2] = step(3, { seen: true });
  assert.equal(playIndex(steps, "tmdb:3"), null);
  assert.equal(playIndex(steps, "tmdb:99"), null);
});
test("the page asks again for journeys whose steps are old, not for the hero's", () => {
  assert.deepEqual(stepsToLoad(["a", "b", "c", "d"], "a", (id) => id === "c"), ["b", "d"]);
  assert.match(readFileSync(new URL("../src/screens/Journeys.tsx", import.meta.url), "utf8"), /!!freshJourney\(x\)/); // (peekJourney also gives old steps)
});
test("only a journey's picture is cleared when it fails; a library hero keeps the one it has", () => {
  const src = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
  assert.match(src("components/Backdrop.tsx"), /else if \(clearOnFail\) setLayers\(\[\]\)/);
  assert.match(src("components/JourneyHero.tsx"), /clearOnFail/);
  assert.match(src("screens/Journey.tsx"), /clearOnFail/);
  assert.doesNotMatch(src("components/Hero.tsx"), /clearOnFail/);
});
test("the list of offered films: each once, newest last, capped", () => {
  assert.deepEqual(offered(["a", "b", "c"], "a", 9), ["b", "c", "a"]);
  assert.deepEqual(offered(["a", "b", "c"], "d", 2), ["c", "d"]);
});
test("progress is what was seen, not a place on the path", () => {
  assert.equal(yourJourneyLine("Quiet films", "active", 41, 9, 182), "Your journey: Quiet films · 9 of 182 seen");
  assert.equal(kicker("Quiet films", 9, 182), "QUIET FILMS · 9 OF 182 SEEN");
});
test("resume comes from the server only", () => {
  assert.equal(step(1).resume, false);
  const s = parseStep({ title: "A", source: "library", itemId: "a1", resume: true, resumeAt: 50 }, "")!;
  assert.deepEqual([s.resume, s.resumeAt], [true, 50]);
});
test("every screen asks the one offered film, and playing another skips nothing", () => {
  const src = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
  for (const f of ["components/JourneyHero.tsx", "screens/Journey.tsx", "screens/journeyPlay.ts"]) {
    assert.match(src(f), /offeredIndex\(j\)/, f);
    assert.doesNotMatch(src(f), /\bnowIndex\(/, f);
  }
  assert.doesNotMatch(src("screens/journeyPlay.ts"), /"skip"/);
  assert.match(src("screens/journeyPlay.ts"), /shown \? playIndex\(j\.steps, shown\) : offeredIndex\(j\)/);
  assert.match(src("api/journeysV1.ts"), /const now = offeredIndex\(j\);\n {2}return now == null \? null : \{ journey: j/); // the Home slide
});
