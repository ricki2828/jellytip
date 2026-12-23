import { test } from "node:test";
import assert from "node:assert/strict";
import { availability, iptvLanguageNote, matchTier, norm, rankEntries } from "../src/lib/searchRank.ts";
import type { SearchEntry } from "../src/lib/search.ts";

const e = (key: string, title: string, o: Partial<SearchEntry> = {}): SearchEntry => ({ key, kind: "film", source: "library", title, score: 1, quality: [], tech: [], ...o });

test("a leading article does not break an exact match", () => {
  assert.equal(matchTier("The Office", "office"), 0);
});

test("norm and tiers", () => {
  assert.equal(norm("The Office (US)"), "office us");
  assert.equal(matchTier("Léon", "leon"), 0);
  assert.equal(matchTier("Heat 2", "heat"), 1);
  assert.equal(matchTier("Mean Streets", "heat"), 2);
});

test("exact title ranks first even with a lower server score", () => {
  const list = [e("a", "Heatwave", { score: 9 }), e("b", "Heat", { score: 1 }), e("c", "Heat Seekers", { score: 5 })];
  assert.deepEqual(rankEntries(list, "heat").map((x) => x.key), ["b", "a", "c"]);
});

test("within a tier library beats IPTV beats not-available, then score", () => {
  const list = [e("d", "Heat", { source: "discover", tmdbId: 1, score: 9 }), e("i", "Heat", { source: "iptv", iptvId: "1:m:1", score: 9 }), e("l", "Heat", { score: 1 })];
  assert.deepEqual(rankEntries(list, "heat").map((x) => x.key), ["l", "i", "d"]);
});

test("availability labels", () => {
  assert.deepEqual(["library", "iptv", "discover"].map((s) => availability({ source: s as SearchEntry["source"] })), ["Library", "IPTV", "Not available"]);
});

test("IPTV language is flagged unconfirmed only when a language was asked for", () => {
  const iptv = e("i", "Léon", { source: "iptv", iptvId: "1:m:1" });
  assert.equal(iptvLanguageNote(iptv, { filters: { language: "fr" } }), "Language not confirmed");
  assert.equal(iptvLanguageNote(iptv, { filters: {} }), null);
  assert.equal(iptvLanguageNote(e("l", "Léon"), { filters: { language: "fr" } }), null);
});

test("year range boosts matching years inside a tier", () => {
  const list = [e("a", "Wonder Woman", { year: 2017, score: 9 }), e("b", "Wonder Woman", { year: 1984, score: 1 })];
  assert.deepEqual(rankEntries(list, "wonder woman", { from: 1984, to: 1984 }).map((x) => x.key), ["b", "a"]);
  assert.deepEqual(rankEntries(list, "wonder woman").map((x) => x.key), ["a", "b"]);
});

