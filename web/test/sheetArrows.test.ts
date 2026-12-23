// Arrow keys only visit [data-nav] (lib/spatial.ts), so every button of a title page's More sheet needs it.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const src = (p: string) => readFileSync(new URL(`../src/${p}`, import.meta.url), "utf8");

test("every button in the More sheet of the title and journey pages is reachable with the arrow keys", () => {
  for (const f of ["screens/Details.tsx", "screens/iptv/IptvDetails.tsx", "screens/Journey.tsx"]) {
    const s = src(f);
    const sheet = s.slice(s.search(/<CinemaSheet\s/), s.indexOf("</CinemaSheet>"));
    const buttons = sheet.split("<button").slice(1).map((b) => b.slice(0, 160));
    assert.ok(buttons.length >= 2, f);
    for (const b of buttons) assert.match(b, /data-nav/, `${f}: ${b}`);
  }
  assert.match(src("components/CinemaSheet.tsx"), /className="cs-close" type="button" data-nav/);
});

test("the delete question keeps the arrow keys to itself", () => {
  assert.match(src("components/DeleteFromServer.tsx"), /role="alertdialog" data-modal/);
});
