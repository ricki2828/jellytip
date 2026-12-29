// The person's own list is "My list" on every screen; all its words come from lib/listWords.ts. NOW is what those words are at the moment.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { LIST_WORDS } from "../src/lib/listWords.ts";
import { parseRows } from "../src/lib/rows.ts";
import { DEFAULT_FILTERS, activeChips } from "../src/lib/libraryFilters.ts";

const NOW = {
  words: { name: "My list", add: "+ My list", addTo: "Add to my list", isIn: "In my list", failed: "Couldn't update my list. Try again." },
  films: "My list · Movies",
  shows: "My list · Shows",
};
const read = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");

test("rows, buttons and messages say it one way", () => {
  assert.deepEqual(LIST_WORDS, NOW.words);
  const row = (family: string, title: string) => parseRows([{ id: "a", family, title, itemIds: ["x"] }])?.[0].title;
  assert.equal(row("mylist", "My list · Films"), NOW.films); // the server's titles
  assert.equal(row("mylist", "My list · Shows"), NOW.shows);
  assert.equal(row("list", "My list of storms"), "My list of storms"); // somebody's own list keeps its name
  assert.deepEqual(activeChips({ ...DEFAULT_FILTERS, favorite: true }).map((c) => c.label), [NOW.words.name]);
});

test("no other file spells the list's name itself", () => {
  const files = readdirSync(new URL("../src/", import.meta.url), { recursive: true, encoding: "utf8" }).filter((f) => /\.tsx?$/.test(f));
  assert.ok(files.length > 200);
  for (const f of files) {
    if (f === "lib/listWords.ts") continue;
    const code = read(f).replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|\s)\/\/.*$/gm, "");
    assert.ok(!/\bmy list\b|(?:in|to|update) favorites\b|\+ favorites\b/i.test(code), f);
  }
});

test("the tab and the page behind it take the same words", () => {
  assert.match(read("lib/navModel.ts"), /key: "favorites", href: "#\/movies\/mylist", label: LIST_WORDS.name/);
  assert.match(read("lib/myList.ts"), /`\$\{LIST_WORDS\.name\} · /);
});
