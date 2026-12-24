import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

// Headings above rows and page sections are normal letters everywhere (23-Dec), as on the TV.
const css = ["styles.css", "styles/system2030.css"].map((f) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8")).join("\n");

/** The bodies of every rule whose selector list names exactly `selector`. */
const rules = (selector: string) =>
  [...css.replace(/\/\*[\s\S]*?\*\//g, "").matchAll(/([^{}]+)\{([^{}]*)\}/g)].filter((m) => m[1].split(",").some((s) => s.trim() === selector)).map((m) => m[2]);

test("row and section titles are not turned into capitals", () => {
  for (const s of [".row-title", ".settings-head", ".taste-card h2", ".cs-group-label"]) {
    const found = rules(s);
    assert.ok(found.length > 0, `${s} has a rule`);
    for (const body of found) assert.doesNotMatch(body, /text-transform:\s*(uppercase|capitalize)|small-caps/, s);
  }
  assert.match(rules(".hero-kicker").join(), /uppercase/); // the check does see capitals: kickers keep theirs
});
