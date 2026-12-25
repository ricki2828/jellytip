// Opening a film or show drew an empty black page until the answer came.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { loadingWait } from "../src/lib/loadingWait.ts";

const src = (p: string) => readFileSync(new URL(`../src/${p}`, import.meta.url), "utf8");

test("the title pages, and the wait for their code, draw the loading shapes", () => {
  for (const f of ["screens/Collection.tsx", "screens/Details.tsx", "screens/iptv/IptvDetails.tsx", "screens/MissingTitle.tsx"]) {
    assert.match(src(f), /return <DetailsLoading \/>;/, f);
    assert.doesNotMatch(src(f), /className="details loading" \/>/, f);
  }
  assert.match(src("App.tsx"), /"iptvitem" \|\| route\.name === "title" \|\| route\.name === "collection" \? <DetailsLoading \/> : null/);
});
test("it says it is loading to a screen reader, and has nothing to focus", () => {
  const c = src("components/DetailsScaffold.tsx");
  const body = c.slice(c.indexOf("export function DetailsLoading"), c.indexOf("export function HeroLogo"));
  assert.match(body, /role="status" aria-label="Loading this title"/);
  assert.doesNotMatch(body, /data-nav|<button/);
});

test("the second copy of the loading page goes on where the first one was", () => {
  const w = loadingWait();
  assert.equal(w.elapsed(1000), 0);
  w.enter();
  assert.equal(w.elapsed(1600), 600, "drawn while the first is still up");
  w.leave(1600);
  assert.equal(w.elapsed(1650), 650, "drawn just after the first left");
  w.enter();
  w.leave(2000);
  assert.equal(w.elapsed(9000), 0, "the next title starts a new wait");
});
