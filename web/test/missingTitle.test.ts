import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { test } from "node:test";
import { mayGet, minutes, MissingMemory, missingPath, parseDetails, pickEntry } from "../src/lib/missingTitle.ts";
import { parseHash } from "../src/lib/routeParse.ts";
import { parseEntry } from "../src/lib/search.ts";

const entry = (x: object = {}) => parseEntry({ kind: "film", source: "discover", title: "Paper & Storm?", year: 2003, tmdbId: 103, ...x })!;

test("a search result that isn't here opens its own page", () => {
  const film = parseHash(`#${missingPath(entry())}`);
  assert.deepEqual([film.name, film.params, film.query.get("t"), film.query.get("y"), film.query.get("original")], ["title", { id: "movie:103", media: "movie", tmdb: "103" }, "Paper & Storm?", "2003", null]);
  const show = parseHash(`#${missingPath(entry({ kind: "series", original: true, year: null }))}`);
  assert.deepEqual([show.params.id, show.query.get("y"), show.query.get("original")], ["tv:103", null, "1"]);
  assert.equal(missingPath({ ...entry(), tmdbId: null }), null);
  assert.equal(missingPath({ ...entry(), source: "library", id: "a".repeat(32) }), null);
});

test("only a film or series number opens the page", () => {
  for (const h of ["#/title", "#/title/movie", "#/title/movie/0", "#/title/movie/12x", "#/title/movie/1234567890", "#/title/person/5", "#/title/movie/..%2f5", "#/title/tv/-1"]) assert.equal(parseHash(h).name, "home", h);
});

test("a tap on a title that isn't here never opens the request itself, wherever it is shown; Get it is on its page", () => {
  const files = (readdirSync("src", { recursive: true }) as string[]).filter((f) => /\.tsx?$/.test(f));
  const asks = files.filter((f) => /<GetItSheet|requestTitle\(/.test(readFileSync(`src/${f}`, "utf8"))).sort();
  assert.deepEqual(asks, ["api/companion.ts", "components/GetItSheet.tsx", "screens/Details.tsx", "screens/MissingTitle.tsx"]);
  const opens = files.filter((f) => /openPick\(|openMissing\(/.test(readFileSync(`src/${f}`, "utf8"))).sort();
  assert.deepEqual(files.filter((f) => /journeys\/[^\n]*\/get\b/.test(readFileSync(`src/${f}`, "utf8"))), [], "a journey doesn't ask either");
  assert.deepEqual(opens, ["components/JourneyHero.tsx", "components/SearchTiles.tsx", "components/ServerRow.tsx", "components/TrendingRow.tsx", "components/specials/Specials.tsx", "lib/openMissing.ts", "screens/Collection.tsx", "screens/CollectionRow.tsx", "screens/Discover.tsx", "screens/Person.tsx"]);
});

test("a title from a list, a collection or Discover as its page wants it", () => {
  const show = pickEntry({ title: "Paper & Storm?", year: 2003, tmdbId: 103, mediaType: "tv", posterUrl: "p", state: "downloading", progress: 40 })!;
  assert.deepEqual([show.kind, show.requested, show.progress, show.posterUrl], ["series", "downloading", 40, "p"]);
  assert.equal(parseHash(`#${missingPath(show)}`).params.id, "tv:103");
  const film = pickEntry({ title: "Rain", tmdbId: 7, state: "none", progress: 3 })!;
  assert.deepEqual([film.kind, film.year, film.requested, film.progress, missingPath(film)], ["film", null, null, null, "/title/movie/7?t=Rain"]);
  assert.equal(pickEntry({ title: "Rain" }), null);
});

test("the answer: only for this title, and only when the server says Get it may be shown", () => {
  const raw = { tmdbId: 103, title: "Paper Storm", year: 2003, overview: "Rain.", genres: ["Drama", 4], runtime: 7500, rating: 7.1, cast: [{ name: "Ana Whitlock", character: null }, { name: "" }, 3], requested: { state: "downloading", progress: 40 }, canGet: true };
  const d = parseDetails(raw, 103)!;
  assert.deepEqual([d.title, d.genres, d.cast.length, d.requested, d.progress, d.backdrop, d.seasons], ["Paper Storm", ["Drama"], 1, "downloading", 40, null, null]);
  assert.equal(parseDetails(raw, 104), null);
  assert.equal(parseDetails({ ...raw, canGet: false }, 103), null);
  for (const junk of [null, 3, [], {}, { tmdbId: 103, canGet: true }]) assert.equal(parseDetails(junk, 103), null);
});

test("Get it shows when the server allows it; while it can't say, only for a title the person's own search offered", () => {
  assert.deepEqual((["loading", "ok", "denied", "failed"] as const).map((a) => [mayGet(a, true), mayGet(a, false)]), [[true, false], [true, true], [false, false], [true, false]]);
});

test("what was asked for shows on Back, for that person only; a film and a show with one number are two titles", () => {
  const m = new MissingMemory();
  m.open("sam", entry());
  assert.equal(m.entry("sam", "movie", 103)?.title, "Paper & Storm?");
  assert.equal(m.entry("sam", "tv", 103), null);
  m.ask("sam", "movie", 103);
  assert.deepEqual([m.asked("sam", entry()), m.asked("sam", entry({ kind: "series" }))], [true, false]);
  assert.equal(m.asked("kim", entry()), false);
  assert.equal(m.entry("kim", "movie", 103), null);
  assert.equal(m.asked("sam", entry()), false, "gone after someone else was here");
});

test("a removed request can be asked for again; an unreadable state is not a removed one", () => {
  const raw = { tmdbId: 103, title: "Paper Storm", canGet: true };
  assert.deepEqual([parseDetails(raw, 103)!.stateKnown, parseDetails({ ...raw, requested: null }, 103)!.stateKnown], [false, true]);
  assert.deepEqual([parseDetails({ ...raw, itemId: "a".repeat(32) }, 103)!.itemId, parseDetails({ ...raw, itemId: "../x" }, 103)!.itemId], ["a".repeat(32), null]);
  const m = new MissingMemory();
  m.ask("sam", "movie", 103, 1000);
  assert.equal(m.forget("sam", "movie", 103, 21_000), false, "the server's list may be from before the request");
  assert.equal(m.asked("sam", entry()), true);
  assert.equal(m.forget("sam", "movie", 103, 40_000), true);
  assert.equal(m.asked("sam", entry()), false);
  m.ask("sam", "movie", 103);
  m.newSearch();
  assert.equal(m.asked("sam", entry()), false);
});

test("running time in words", () => assert.deepEqual([null, 20, 2700, 7200, 7500].map(minutes), [null, null, "45 min", "2 h", "2 h 5 min"]));
