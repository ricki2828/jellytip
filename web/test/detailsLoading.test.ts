// Opening a film or show drew an empty black page until the answer came.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const src = (p: string) => readFileSync(new URL(`../src/${p}`, import.meta.url), "utf8");

test("the title pages, and the wait for their code, draw the loading shapes", () => {
  for (const f of ["screens/Collection.tsx", "screens/Details.tsx", "screens/iptv/IptvDetails.tsx"]) {
    assert.match(src(f), /return <DetailsLoading \/>;/, f);
    assert.doesNotMatch(src(f), /className="details loading" \/>/, f);
  }
  assert.match(src("App.tsx"), /"iptvitem" \? <DetailsLoading \/> : null/);
});
test("it says it is loading to a screen reader, and has nothing to focus", () => {
  const c = src("components/DetailsScaffold.tsx");
  const body = c.slice(c.indexOf("export function DetailsLoading"), c.indexOf("export function HeroLogo"));
  assert.match(body, /role="status" aria-label="Loading this title"/);
  assert.doesNotMatch(body, /data-nav|<button/);
});
