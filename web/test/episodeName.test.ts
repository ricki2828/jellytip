import test from "node:test";
import assert from "node:assert/strict";
import { episodeLine, episodeName } from "../src/lib/episodeName.ts";

const n = (t: string | null, no = 3, ...shows: string[]) => episodeName(t, no, ...(shows.length ? shows : ["Harbour Watch"]));

test("the show's name and the code go, the episode's own name stays", () => {
  assert.equal(n("Harbour Watch (2026) - S01E03 - Low Water"), "Low Water");
  assert.equal(n("Harbour Watch S01E03 Low Water"), "Low Water");
  assert.equal(n("harbour watch - 1x03 - Low Water"), "Low Water");
  assert.equal(n("S01E03 - Harbour Watch - Low Water"), "Low Water");
  assert.equal(n("Harbour Watch - Low Water"), "Low Water");
  assert.equal(n("Crab & Kelp - S01E03 - Tide", 3, "Crab and Kelp (2020)"), "Tide");
  assert.equal(n("Café Nine - S01E03 - Soup", 3, "Cafe Nine"), "Soup");
});
test("nothing real left: null, and the tile says Episode 3 once", () => {
  for (const t of ["Harbour Watch (2026) - S01E03", "Harbour Watch", "S01E03", "Episode 3", "Ep. 3", "", null]) assert.equal(n(t), null, String(t));
  assert.equal(episodeLine(null, 3, " · "), "Episode 3");
  assert.equal(episodeLine("Low Water", 3, ". "), "3. Low Water");
});
test("a real title is never cut", () => {
  for (const t of ["The Harbour Watch Murders", "Harbour Watch Murders", "Harbour Watch: The Return", "Low Water", "Episode 12", "4x4", "3 Men", "...And Goodnight", "Se7en"]) assert.equal(n(t), t, t);
});

test("a title that ends in just a code is only the number again, as on the TV", () => {
  for (const t of ["Hafenwache - S01E03", "EN - Harbour Watch (2026) - S01E03", "Harbour Watch US - S01E03", "Part 3 - S01E03"]) assert.equal(n(t), null, t);
  assert.equal(n("4x4", 4), null);
  assert.equal(n("The Crossing - Episode 3"), "The Crossing - Episode 3");
});
