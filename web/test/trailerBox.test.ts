// Phone title page: the still, the playing trailer and the fade cover the same box. The trailer once filled the whole block,
// behind the title and the buttons, while the fade ended in black halfway: a dark line across the trailer.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

// (system2030.css loads after styles.css: a rule there wins)
const css = ["styles.css", "styles/system2030.css"].map((f) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8")).join("\n").replace(/\/\*[\s\S]*?\*\//g, "");

/** The bodies of `selector { … }` rules that sit inside an @media block. */
function mediaRules(selector: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let head = "";
  for (let i = 0; i < css.length; i++) {
    const c = css[i];
    if (c === "{") {
      if (head.trim() === selector && depth === 1) out.push(css.slice(i + 1, css.indexOf("}", i)));
      depth++;
      head = "";
    } else if (c === "}") {
      depth--;
      head = "";
    } else if (c === ";") head = "";
    else head += c;
  }
  return out;
}
const prop = (body: string, name: string) => new RegExp(`(?:^|[;\\s])${name}:\\s*([^;]+);`).exec(body)?.[1].trim();

test("phone title page: picture, trailer and fade are one box", () => {
  const hero = mediaRules(".details-hero").find((b) => prop(b, "--picture-h"));
  assert.ok(hero, "the phone rule names the picture's height");
  assert.equal(prop(hero, "height"), "auto"); // (the block also holds the text, so 100% of it is not the picture)
  for (const s of [".details-hero .backdrop", ".details-hero .hero-trailer", ".details-hero .scrim-bottom"]) {
    const rules = mediaRules(s);
    assert.equal(rules.length, 1, `${s} has one phone rule`);
    // (the fade goes 1px over the edge: with fractional pixels the trailer's last row stayed lit under it)
    assert.equal(prop(rules[0], "height"), s.endsWith("scrim-bottom") ? "calc(var(--picture-h) + 1px)" : "var(--picture-h)", s);
  }
  for (const s of [".details-hero .hero-trailer", ".details-hero .scrim-bottom"]) assert.equal(prop(mediaRules(s)[0], "inset"), "0 0 auto 0", s);
  // Trailers with black bars baked in (up to 13% of the height) must not show the bar's edge: the fade is black before it starts
  const black = /var\(--night\) (\d+)%\)/.exec(prop(mediaRules(".details-hero .scrim-bottom")[0], "background") ?? "");
  assert.ok(black && Number(black[1]) <= 87, "the fade ends above the bars");
});
