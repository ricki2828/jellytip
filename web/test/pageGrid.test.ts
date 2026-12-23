// Each screen loads only its own stylesheet, so a rule a screen needs must be in a file that screen loads.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const src = (p: string) => readFileSync(new URL(`../src/${p}`, import.meta.url), "utf8");
const rule = (css: string, sel: string) => css.replace(/\/\*[\s\S]*?\*\//g, "").split("}").find((r) => r.split("{")[0].trim() === sel)?.split("{")[1];

test("Ways to watch keeps the page margin that system2030.css gives it", () => {
  assert.match(rule(src("styles/system2030.css"), ".ways-list") ?? "", /margin:\s*0 var\(--gutter\)/);
  assert.doesNotMatch(rule(src("components/WaysToWatch.css"), ".ways-list") ?? "", /margin/);
});

test("the buttons at the end of Home are styled by a file Home loads", () => {
  assert.match(rule(src("styles.css"), ".home-open") ?? "", /margin:[^;]*var\(--pad\)/);
});

test("the details page loads the style of its own Next pill", () => {
  assert.match(src("components/DetailsScaffold.tsx"), /import "\.\/EpisodePlaceholder\.css"/);
});

test("pages with their own side padding do not indent the title and the empty line again", () => {
  const css = src("styles.css");
  for (const [file, cls] of [["Channels", "channels"], ["Collections", "collections"], ["Inbox", "inbox"], ["MovieNight", "mnight"], ["Recap", "recap"]]) {
    assert.match(rule(src(`screens/${file}.css`), `.${cls}`) ?? "", /padding:[^;]*var\(--pad\)/, file);
    assert.match(css, new RegExp(`:is\\([^)]*\\.${cls}\\b[^)]*\\) \\.page-title`), file);
  }
});
