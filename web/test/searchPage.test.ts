// The Search page's groups: the server's own, the same ones built from an older answer, and merging a later answer. Invented titles.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parseSearch } from "../src/lib/search.ts";
import { parseIntent } from "../src/lib/searchIntent.ts";
import { announcement, dayTime, episodeLine, getButton, isEmptyPage, liveWhen, mergePage, pageFromItems, positionOf, titleLine, toPage, withoutGone, type Page } from "../src/lib/searchPage.ts";

const H = (i: number) => i.toString(16).padStart(32, "0");
const lib = (i: number, title: string, x: object = {}) => ({ kind: "film", source: "library", id: H(i), title, year: 2000 + i, tmdbId: 100 + i, score: 0.5, ...x });
const tv = (i: number, title: string, x: object = {}) => ({ kind: "film", source: "iptv", iptvId: `p1:m:${i}`, title, year: 2000 + i, tmdbId: 100 + i, score: 0.5, ...x });
const get = (i: number, title: string, x: object = {}) => ({ kind: "film", source: "discover", title, year: 2000 + i, tmdbId: 100 + i, posterUrl: null, requested: null, score: 0.4, ...x });
const ch = { id: "p1:11", name: "Sport One", num: 11, logo: null };
const prog = (title: string, start: number) => ({ kind: "programme", title, start, stop: start + 3600, channel: ch });
const base = (q: string) => ({ q, parsed: { text: q, filters: {} }, groups: [] as unknown[] });
const page = (raw: object, words = "storm", admin = false) => toPage(parseSearch(raw)!, words, parseIntent(words), admin);
const grouped = (best: unknown, sections: [string, unknown[]][], x: object = {}) => page({ ...base("storm"), canGet: true, best, sections: sections.map(([type, items]) => ({ type, items })), ...x });
const names = (p: Page) => p.groups.map((g) => `${g.type}: ${g.items.map((i) => (i.t === "title" || i.t === "person" || i.t === "collection" ? i.e.title : i.t === "programme" ? i.h.title : i.t === "channel" ? i.c.name : i.t === "list" ? i.l.name : i.ep.title)).join(", ")}`);

test("the server's groups come through in its order, every kind of item", () => {
  const p = grouped(null, [
    ["live", [prog("Storm v Harbour", 1000), { kind: "channel", id: "p1:13", name: "Storm TV" }]],
    ["ready", [lib(1, "Storm Watch"), { kind: "episode", source: "iptv", iptvId: "p1:s:5", title: "The Storm", show: "Night Ferry", season: 2, episode: 3 }]],
    ["get", [get(3, "Paper Storm")]],
    ["people", [{ kind: "person", source: "library", personId: H(9), title: "Ana Storm" }]],
    ["more", [{ kind: "collection", source: "library", tmdbCollectionId: 7, title: "The Storm Trilogy" }, { kind: "list", slug: "wet", name: "Wet films", count: 4 }]],
  ]);
  assert.deepEqual(names(p), ["live: Storm v Harbour, Storm TV", "ready: Storm Watch, The Storm", "get: Paper Storm", "people: Ana Storm", "more: The Storm Trilogy, Wet films"]);
  assert.equal(p.best, null);
});

test("malformed items and unknown groups are left out; an empty group has no heading", () => {
  const p = grouped({ kind: "film", source: "library", title: "No id" }, [["ready", [{ kind: "film" }, null, lib(1, "Storm Watch")]], ["surprise", [lib(2, "X")]], ["people", []], ["live", [{ kind: "programme", title: "No times" }]]]);
  assert.deepEqual(names(p), ["ready: Storm Watch"]);
  assert.equal(p.best, null);
});

test("Get it shows only when the server says canGet, whatever the person is", () => {
  const sections = [{ type: "ready", items: [lib(1, "Storm Watch")] }, { type: "get", items: [get(3, "Paper Storm")] }];
  const p = (canGet: unknown, admin: boolean) => names(page({ ...base("storm"), canGet, best: null, sections }, "storm", admin));
  assert.deepEqual(p(true, false), ["ready: Storm Watch", "get: Paper Storm"]);
  for (const no of [false, undefined, "yes"]) assert.deepEqual(p(no, true), ["ready: Storm Watch"], String(no));
});

test("a later answer never moves what is on screen: new items go to the end of their own group", () => {
  const a = grouped(lib(1, "Storm"), [["ready", [lib(2, "Storm Watch"), lib(3, "Storm Riders")]], ["live", [prog("Storm v Harbour", 1000)]], ["people", [{ kind: "person", source: "library", personId: H(9), title: "Ana Storm" }]]]);
  // the same words again: another order, another best, new items in front, and two groups that were not there
  const b = grouped(lib(8, "Storm Front"), [
    ["live", [prog("Storm v Rovers", 500), prog("Storm v Harbour", 1000)]],
    ["ready", [lib(7, "Early Storm"), lib(3, "Storm Riders"), lib(1, "Storm")]],
    ["get", [get(5, "Paper Storm")]],
    ["more", [{ kind: "list", slug: "wet", name: "Wet films" }]],
  ]);
  const m = mergePage(a, b);
  assert.equal(m.best?.e.title, "Storm");
  assert.deepEqual(names(m), ["ready: Storm Watch, Storm Riders, Storm Front, Early Storm", "live: Storm v Harbour, Storm v Rovers", "people: Ana Storm", "get: Paper Storm", "more: Wet films"]);
  // every item that was on screen is still at its index, under its key
  a.groups.forEach((g, i) => g.items.forEach((it, j) => assert.equal(m.groups[i].items[j].key, it.key)));
  assert.deepEqual(names(mergePage(m, b)), names(m), "the same answer again changes nothing");
});

test("a part asked for alone that says nothing about Get it doesn't take the group off the page", () => {
  const a = grouped(null, [["ready", [lib(2, "Storm Watch")]], ["get", [get(3, "Paper Storm")]]]);
  assert.deepEqual(names(mergePage(a, grouped(null, [["ready", [tv(7, "Late Storm")]]], { canGet: undefined }))), ["ready: Storm Watch, Late Storm", "get: Paper Storm"]);
});

test("the original of a foreign dub stands beside it; any other title that plays here is not offered again", () => {
  const a = grouped(lib(1, "Storm"), [["ready", [tv(3, "Paper Storm")]], ["get", [get(3, "Paper Storm", { original: true }), get(1, "Storm"), get(4, "Storm Season")]]]);
  assert.deepEqual(names(a), ["ready: Paper Storm", "get: Paper Storm, Storm Season"]);
  const flags = (p: Page) => p.groups[1].items.map((i) => i.t === "title" && i.e.source === "discover" && !!i.e.original);
  assert.deepEqual(flags(a), [true, false]);
  // the discover part asked for alone repeats them, without the flag
  const m = mergePage(a, grouped(null, [["get", [get(3, "Paper Storm"), get(1, "Storm"), get(4, "Storm Season")]]]));
  assert.deepEqual(names(m), names(a));
  assert.deepEqual(flags(m), [true, false]);
  // the same number is another title when it is a show
  assert.deepEqual(names(grouped(null, [["ready", [tv(3, "Paper Storm")]], ["get", [get(3, "Paper Storm", { kind: "series" })]]])), ["ready: Paper Storm", "get: Paper Storm"]);
});

test("a dub that turns up later takes the Get it place, and its original joins with a key of its own", () => {
  const a = grouped(null, [["ready", [lib(2, "Storm Watch")]], ["get", [get(3, "Paper Storm"), get(4, "Storm Season")]]]);
  const m = mergePage(a, grouped(null, [["ready", [tv(3, "Paper Storm")]], ["get", [get(3, "Paper Storm", { original: true })]]]));
  assert.deepEqual(names(m), ["ready: Storm Watch", "get: Paper Storm, Storm Season, Paper Storm"]);
  const keys = m.groups[1].items.map((i) => i.key);
  assert.equal(new Set(keys).size, 3, keys.join());
});

test("the original is on screen first: the dub that comes later does not take its place", () => {
  const m = mergePage(grouped(null, [["get", [get(3, "Paper Storm", { original: true })]]]), grouped(null, [["ready", [tv(3, "Paper Storm")]]]));
  assert.deepEqual(names(m), ["get: Paper Storm", "ready: Paper Storm"]);
  const it = m.groups[0].items[0];
  assert.ok(it.t === "title" && it.e.source === "discover");
});

test("a best match that comes late does not push the page down", () => {
  const m = mergePage(grouped(null, [["ready", [lib(2, "Storm Watch")]]]), grouped(lib(1, "Storm"), []));
  assert.equal(m.best, null);
  assert.deepEqual(names(m), ["ready: Storm Watch, Storm"]);
  // ... but with nothing on screen it leads
  assert.equal(mergePage(grouped(null, []), grouped(lib(1, "Storm"), [])).best?.e.title, "Storm");
});

test("one entry per title: a copy found later takes the Get it place, never a second one", () => {
  const a = grouped(null, [["ready", [lib(2, "Storm Watch")]], ["get", [get(3, "Paper Storm"), get(4, "Storm Season")]]]);
  const m = mergePage(a, grouped(null, [["ready", [tv(3, "Paper Storm"), tv(2, "Storm Watch")]], ["get", [get(2, "Storm Watch"), get(4, "Storm Season", { requested: { state: "downloading", progress: 40 } })]]]));
  assert.deepEqual(names(m), ["ready: Storm Watch", "get: Paper Storm, Storm Season"]);
  const [paper, season] = m.groups[1].items;
  assert.ok(paper.t === "title" && paper.e.source === "iptv" && paper.key === "d:film:103", "playable now, same place, same key");
  assert.ok(season.t === "title" && season.e.requested === "downloading" && season.e.progress === 40, "its state is refreshed");
  assert.ok(m.groups[0].items[0].t === "title" && m.groups[0].items[0].e.source === "library", "the library copy stays");
});

test("a title without a TMDB id is the same one by name and year; text ids count as ids", () => {
  const m = mergePage(grouped(null, [["ready", [lib(2, "The Storm Watch", { tmdbId: null })]]]), grouped(null, [["ready", [tv(2, "Storm Watch")]]]));
  assert.deepEqual(names(m), ["ready: The Storm Watch"]);
  assert.equal(grouped(null, [["ready", [lib(2, "Storm Watch", { tmdbId: "102" }), tv(9, "Another name", { tmdbId: 102 })]]]).groups[0].items.length, 1);
});

// ---------- an answer without `sections` ----------

const OLD = {
  ...base("storm"),
  groups: [
    { type: "live", items: [prog("Storm v Harbour", 1000)] },
    { type: "channels", items: [{ id: "p1:13", name: "Storm TV" }] },
    { type: "discover", items: [{ tmdbId: 105, mediaType: "movie", title: "Paper Storm", year: 2005 }, { tmdbId: 106, mediaType: "tv", title: "Stormfront", year: 2020 }] },
    { type: "lists", items: [{ slug: "wet", name: "Wet films" }] },
  ],
  results: [lib(1, "Storm", { score: 0.99 }), tv(2, "Storm Watch", { score: 0.9 }), { kind: "person", source: "library", personId: H(9), title: "Ana Storm", score: 0.8 }, get(5, "Paper Storm", { score: 0.7 }), { kind: "collection", source: "library", tmdbCollectionId: 7, title: "The Storm Trilogy", score: 0.6 }],
};

test("today's answer gives the same groups; Get it is then for admins", () => {
  const p = page(OLD, "storm", true);
  assert.equal(p.best?.e.title, "Storm");
  assert.deepEqual(names(p), ["ready: Storm Watch", "live: Storm v Harbour, Storm TV", "get: Stormfront, Paper Storm", "people: Ana Storm", "more: The Storm Trilogy, Wet films"]);
  assert.equal(p.canGet, true);
  const other = page(OLD, "storm", false);
  assert.equal(other.canGet, false);
  assert.ok(!names(other).some((x) => x.startsWith("get")));
});

test("today's answer for a team or league puts live first, with no best match", () => {
  const p = page({ ...OLD, parsed: { text: "storm", filters: { sport: "rugby" } } });
  assert.equal(p.best, null);
  assert.deepEqual(names(p).map((x) => x.split(":")[0]), ["live", "ready", "people", "more"]);
  assert.equal(p.groups[1].items.length, 2, "the title is not lost");
});

test("best match without the server's word: the title itself or its beginning, never a loose hit or something to get", () => {
  const best = (words: string, list: object[]) => page({ ...base(words), results: list }, words, true).best?.e.title ?? null;
  assert.equal(best("storm", [lib(1, "Storm Watch")]), "Storm Watch");
  assert.equal(best("harb", [lib(1, "Storm Harbour")]), null);
  assert.equal(best("st", [lib(1, "Storm Watch")]), null);
  assert.equal(best("paper storm", [get(1, "Paper Storm"), lib(2, "Storm Watch")]), null);
  assert.equal(best("watch storm", [lib(1, "Storm")]), "Storm");
});

test("a server from before `results` still gives a page, and so does Jellyfin's own search", () => {
  const p = page({ ...base("storm"), groups: [{ type: "films", items: [{ id: H(1), name: "Storm Watch", year: 2001, kind: "Movie" }] }, { type: "iptv", items: [{ iptvId: "p1:s:4", name: "Storm Riders", kind: "series" }] }, { type: "people", items: [{ personId: H(9), name: "Ana Storm" }] }] });
  assert.deepEqual([p.best?.e.title, ...names(p)], ["Storm Watch", "ready: Storm Riders", "people: Ana Storm"]);
  const j = pageFromItems(
    [{ Id: H(1), Name: "Harbour", Type: "Movie" }, { Id: H(2), Name: "The Storm", Type: "Episode", SeriesId: H(3), SeriesName: "Night Ferry", ParentIndexNumber: 2, IndexNumber: 4 }] as never,
    parseIntent("storm"),
  );
  assert.deepEqual(names(j), ["ready: Harbour, The Storm"]);
  assert.equal(j.canGet, false);
  assert.ok(isEmptyPage(pageFromItems([], parseIntent("storm"))));
});

test("lines, the spoken summary and positions", () => {
  const p = grouped(lib(1, "Storm"), [["ready", [lib(2, "Storm Watch", { kind: "series", seasons: 3 })]], ["people", [{ kind: "person", source: "library", personId: H(9), title: "Ana Storm" }]]]);
  const show = p.groups[0].items[0];
  assert.ok(show.t === "title");
  assert.equal(titleLine(show.e), "2002 · 3 seasons");
  assert.equal(titleLine({ ...show.e, season: 2, episode: 3 }), "2002 · S2 E3");
  assert.equal(titleLine(p.best!.e), "2001 · Film");
  assert.equal(episodeLine({ source: "library", showId: H(1), title: "The Storm", show: "Night Ferry", season: 2, episode: 3, poster: null }), "Night Ferry · S2 E3");
  assert.equal(announcement(p, "storm"), "Best match: Storm, 1 ready to watch, 1 person");
  assert.equal(announcement(grouped(null, []), "zzqx"), "Nothing found for zzqx");
  assert.deepEqual([positionOf(p, p.best!.key), positionOf(p, show.key), positionOf(p, "no")], [1, 2, 0]);
});

test("the time column: live, replay, today's time, tomorrow, coverage before the start", () => {
  const at = (d: number, hh: number) => new Date(2026, 11, d, hh, 30).getTime() / 1000;
  const now = at(23, 18);
  const w = (start: number, x: object = {}) => liveWhen({ start, stop: start + 7200, startsAt: null, phase: null, replay: false, fixture: null, ...x }, now);
  assert.deepEqual(w(at(23, 17)), { label: "LIVE", time: null, on: true });
  assert.deepEqual(w(at(23, 17), { replay: true }), { label: "REPLAY", time: null, on: true });
  assert.deepEqual(w(at(23, 21)), { label: "9:30 pm", time: null, on: false });
  assert.deepEqual(w(at(24, 9)), { label: "Tomorrow", time: "9:30 am", on: false });
  assert.deepEqual(w(at(26, 9)), { label: "Sat", time: "9:30 am", on: false });
  assert.deepEqual(w(at(23, 18), { startsAt: at(23, 19), phase: "pre" }), { label: "7:30 pm", time: "Coverage is on", on: true });
  assert.deepEqual(w(at(23, 19), { startsAt: at(23, 20) }), { label: "8:30 pm", time: null, on: false }, "coverage has not begun: the game's own time");
  assert.equal(dayTime(at(23, 21), now), "Today 9:30 pm");
  assert.equal(dayTime(at(24, 9), now), "Tomorrow 9:30 am");
});

// ---------- the review's findings (23-Dec) ----------

test("the Get it button: a film on its way is done, a show on its way can still get more seasons", () => {
  const btn = (x: object, added = false) => {
    const it = grouped(null, [["get", [get(3, "Paper Storm", x)]]]).groups[0].items[0];
    assert.ok(it.t === "title");
    const { word, done, state, progress, label } = getButton(it.e, added);
    return [word, done, state, progress, label];
  };
  const down = { requested: { state: "downloading", progress: 40 } };
  assert.deepEqual(btn({}), ["Get it", false, null, null, "Get it: Paper Storm, 2003 · Film"]);
  assert.deepEqual(btn({ original: true }), ["Get the original", false, null, null, "Get the original: Paper Storm, 2003 · Film"]);
  assert.deepEqual(btn(down), ["Downloading 40%", true, "downloading", 40, "Paper Storm, 2003 · Film, Downloading 40%"]);
  assert.deepEqual(btn({ ...down, kind: "series", seasons: 2 }), ["Downloading 40%", false, "downloading", 40, "Paper Storm, 2003 · 2 seasons, Downloading 40%. Get more seasons"]);
  assert.deepEqual(btn({}, true).slice(0, 3), ["Requested", true, "requested"]);
});

test("the server's groups decide about a dub themselves, also when they name its language", () => {
  const dub = tv(3, "Paper Storm", { lang: "de", originalLang: false });
  assert.deepEqual(names(grouped(null, [["ready", [dub]], ["get", [get(3, "Paper Storm")]]])), ["ready: Paper Storm"], "no `original`: it plays here, so it is not offered");
  assert.deepEqual(names(grouped(null, [["ready", [dub]], ["get", [get(3, "Paper Storm", { original: true })]]])), ["ready: Paper Storm", "get: Paper Storm"]);
  assert.deepEqual(names(grouped(dub, [["get", [get(3, "Paper Storm")]]])), []);
});

test("a request's state comes as an object, in a group and in the old discover list", () => {
  const state = (p: Page) => p.groups.flatMap((g) => g.items).map((i) => i.t === "title" && [i.e.requested, i.e.progress]);
  const req = { requested: { state: "downloading", progress: 40 } };
  assert.deepEqual(state(grouped(null, [["get", [get(3, "Paper Storm", req), get(4, "Storm Season", { requested: { state: "requested" } }), get(5, "Storm Front")]]])), [["downloading", 40], ["requested", null], [null, null]]);
  assert.deepEqual(state(page({ ...base("storm"), groups: [{ type: "discover", items: [{ tmdbId: 9, title: "Paper Storm", mediaType: "movie", ...req }] }] }, "storm", true)), [["downloading", 40]]);
});

test("without groups, the server's own word on live first wins over the guess", () => {
  const live = [{ title: "Harbour v Rovers", start: 1000, stop: 9000, channel: ch }];
  const raw = (x: object) => ({ ...base("the football storm"), parsed: { text: "the football storm", filters: { sport: "football" } }, results: [lib(1, "The Football Storm")], live, ...x });
  const lead = (x: object) => {
    const p = page(raw(x), "the football storm");
    return [p.best?.e.title ?? null, p.groups[0].type];
  };
  assert.deepEqual(lead({ liveFirst: false }), ["The Football Storm", "live"], "the film leads, live is a group under it");
  assert.deepEqual(lead({ liveFirst: true }), [null, "live"]);
  assert.deepEqual(names(page(raw({ liveFirst: true }), "the football storm")), ["live: Harbour v Rovers", "ready: The Football Storm"]);
  assert.deepEqual(names(page(raw({}), "the football storm")), ["live: Harbour v Rovers", "ready: The Football Storm"], "no word from the server: the guess");
});

test("without groups, the original of a foreign dub is still offered, once", () => {
  const old = (dub: object, more: unknown[] = []) => page({ ...base("storm"), results: [tv(3, "Paper Storm Rising", dub), ...more], groups: [{ type: "discover", items: [{ tmdbId: 103, title: "Paper Storm", mediaType: "movie", year: 2003 }] }] }, "storm", true);
  const gets = (p: Page) => p.groups.filter((g) => g.type === "get").flatMap((g) => g.items).map((i) => i.t === "title" && !!i.e.original);
  assert.deepEqual(gets(old({ lang: "de", originalLang: false })), [true]);
  assert.deepEqual(gets(old({ lang: "de" })), [true]);
  assert.deepEqual(gets(old({ lang: "ko", originalLang: true })), [], "its own language is the original");
  assert.deepEqual(gets(old({ lang: "en" })), []);
  assert.deepEqual(gets(old({})), []);
  assert.deepEqual(gets(old({ lang: "de" }, [lib(3, "Paper Storm")])), [], "a proper copy is here too");
  // the two halves in separate answers, either way round
  const dub = page({ ...base("storm"), results: [tv(3, "Paper Storm Rising", { lang: "de" })] }, "storm", true);
  const offer = page({ ...base("storm"), groups: [{ type: "discover", items: [{ tmdbId: 103, title: "Paper Storm", mediaType: "movie", year: 2003 }] }] }, "storm", true);
  assert.equal(gets(mergePage(dub, offer)).length, 1);
  assert.equal(gets(mergePage(offer, dub)).length, 1);
});

test("a title that is gone from the library has no tile, no heading and is not counted", () => {
  const p = grouped(lib(1, "Storm"), [["ready", [lib(2, "Storm Watch")]], ["live", [prog("Storm v Harbour", 1000)]], ["get", [get(3, "Paper Storm")]]]);
  const without = (...ids: number[]) => withoutGone(p, (id) => ids.map(H).includes(id));
  assert.equal(without(7), p, "nothing gone: the same page");
  assert.deepEqual(names(without(2)), ["live: Storm v Harbour", "get: Paper Storm"]);
  assert.equal(announcement(without(2), "storm"), "Best match: Storm, 1 live or upcoming, 1 to get");
  assert.equal(without(1).best, null);
  assert.equal(announcement(withoutGone(grouped(null, [["ready", [lib(2, "Storm Watch")]]]), () => true), "storm"), "Nothing found for storm");
});

test("Search's screen: what was added here is kept for Back, and an empty list page keeps its spacing", () => {
  const read = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
  const screen = read("screens/Search.tsx");
  assert.match(screen, /useState<ReadonlySet<string>>\(restored\?\.requested \?\?/);
  assert.match(screen, /snapshot = \{[^}]*requested: requestedRef\.current/);
  assert.match(read("styles.css"), /\n\.search \.empty \{\n {2}padding-top: 20px;/);
});
