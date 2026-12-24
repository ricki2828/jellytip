import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { failedAfter, heroHeight, heroWidth, pictureToLoad, tmdbHero } from "../src/lib/heroSize.ts";

/** How far a 16:9 picture of this width is stretched to fill the box. */
const stretch = (v: { w: number; h: number; dpr: number }, width: number, details = false) => (Math.max(v.w, (heroHeight(v, details) * 16) / 9) * v.dpr) / width;

test("a tall phone hero asks by its height", () => {
  for (const v of [{ w: 412, h: 915, dpr: 2.625 }, { w: 393, h: 852, dpr: 2.75 }, { w: 360, h: 800, dpr: 3 }]) {
    assert.equal(heroWidth(v), 1920); // (was 800 on a phone: stretched 3.8 times)
    assert.ok(stretch(v, heroWidth(v)) < 1.9, `${v.w}x${v.h}`);
  }
});
test("laptops keep the warmed size", () => {
  for (const v of [{ w: 1920, h: 1080, dpr: 1 }, { w: 1536, h: 864, dpr: 1.25 }, { w: 1440, h: 900, dpr: 2 }]) assert.equal(heroWidth(v), 1920);
});
test("a small box does not ask for the largest", () => {
  const phone = { w: 412, h: 915, dpr: 2.625 };
  assert.ok(heroWidth(phone, true) < 1920);
  assert.ok(stretch(phone, heroWidth(phone, true), true) <= 1);
  assert.equal(heroWidth({ w: 1024, h: 600, dpr: 1 }), 1120);
});
test("a phone on its side: the phone layout", () => {
  const v = { w: 915, h: 412, dpr: 2.625 };
  assert.equal(heroHeight({ ...v, coarse: true }, false), 420);
  assert.equal(heroHeight(v, false), 460); // (a low window on a laptop is not a phone)
});
test("Save-Data keeps the small picture", () => assert.equal(heroWidth({ w: 412, h: 915, dpr: 2.625, saveData: true }), 960));
test("TMDB pictures: larger when needed, never smaller, others untouched", () => {
  const u = (s: string) => `https://image.tmdb.org/t/p/${s}/abc.jpg`;
  assert.equal(tmdbHero(u("w780"), 1920), u("w1920_and_h1080_bestv2"));
  assert.equal(tmdbHero(u("w1280"), 1920), u("w1920_and_h1080_bestv2"));
  assert.equal(tmdbHero(u("w780"), 1200), u("w1280"));
  assert.equal(tmdbHero(u("w1280"), 800), u("w1280"));
  assert.equal(tmdbHero(u("w342"), 1920, true), u("w1280"));
  assert.equal(tmdbHero(u("original"), 1920), u("original"));
  assert.equal(tmdbHero("/jellytip-api/v1/iptv/img/x?s=960", 1920), "/jellytip-api/v1/iptv/img/x?s=960");
  assert.equal(tmdbHero(null, 1920), null);
});
test("a picture that fails: the fallback once, then it stops", () => {
  for (const [wanted, fallback] of [["big", "small"], ["big", null], ["same", "same"]] as const) {
    let failed: string | null = null;
    const asked: string[] = [];
    let url = pictureToLoad(wanted, fallback, failed);
    for (let n = 0; n < 20 && url; n++) {
      asked.push(url);
      failed = failedAfter(failed, wanted, url);
      const next = pictureToLoad(wanted, fallback, failed);
      if (next === url) break; // the effect only runs again for another url
      url = next;
    }
    assert.deepEqual(asked, fallback && fallback !== wanted ? [wanted, fallback] : [wanted]);
  }
});
test("the heights are those of styles.css", () => {
  const css = readFileSync(new URL("../src/styles.css", import.meta.url), "utf8");
  assert.match(css, /\n\.hero \{[^}]*height: 78vh;\s*min-height: 460px/);
  assert.match(css, /\n {2}\.hero \{[^}]*height: 72svh;\s*min-height: 420px/);
  assert.match(css, /\n\.details-hero \{[^}]*height: 92vh;\s*min-height: 520px/);
  assert.match(css, /min\(66vw, 48svh\)/);
  assert.match(css, /@media \(max-width: 760px\), \(hover: none\) and \(pointer: coarse\) and \(max-height: 520px\) \{/);
});
