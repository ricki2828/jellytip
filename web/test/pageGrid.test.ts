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
  for (const [file, cls] of [["Channels", "channels"], ["Collections", "collections"], ["Inbox", "inbox"], ["MovieNight", "mnight"], ["Recap", "recap"], ["Tonight", "tonight"], ["fantasy", "fantasy-page"]]) {
    assert.match(rule(src(`screens/${file}.css`), `.${cls}`) ?? "", /padding:[^;]*var\(--pad\)/, file);
    assert.match(css, new RegExp(`:is\\([^)]*\\.${cls}\\b[^)]*\\) \\.page-title`), file);
  }
});

test("every page under the Live tabs drops its own space for the top bar", () => {
  const live = rule(src("styles.css"), ".live-tabs + :is(.livetv, .channels, .iptv-page, .fantasy-page)") ?? "";
  assert.match(live, /padding-top:\s*12px/);
});

test("a title on a page with its own padding has no side margin, at any width", () => {
  const css = src("styles.css").replace(/\/\*[\s\S]*?\*\//g, "");
  assert.match(css, /:is\(\.channels,[^)]*\) \.page-title \{\s*margin-inline: 0;/);
  assert.match(css, /:is\(\.channels,[^)]*\) \.empty \{\s*padding-inline: 0;/);
  for (const m of src("screens/iptv/iptv.css").matchAll(/\.iptv-card \{[^}]*margin:([^;]*);/g)) assert.match(m[1], /var\(--pad\)/);
});
