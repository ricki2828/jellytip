// jtkit: the generated icon data, JtIcon's markup and the gallery. The generator has its own tests in design/kit.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { JT_ICONS, JT_ICON_NAMES, type JtIconData } from "../src/kit/icons.gen.ts";
import { JT_DURATIONS } from "../src/kit/tokens.gen.ts";
import { loadKit } from "./fixtures/loadKit.ts";

const icons = Object.entries(JT_ICONS) as [string, JtIconData][];
/** Every drawing with the size that picks it. */
const drawings = icons.flatMap(([name, icon]) => [{ name, size: 24, ...icon }, ...(icon.small ? [{ name, size: 18, ...icon.small }] : [])]);
const ACCENT = "var(--accent-jelly)";

test("there is one drawing per master, small ones included", () => {
  const masters = readdirSync(new URL("../../design/kit/icons/", import.meta.url)).filter((f) => f.endsWith(".svg"));
  assert.deepEqual([...JT_ICON_NAMES].sort(), masters.filter((f) => !f.endsWith(".sm.svg")).map((f) => f.slice(0, -4)).sort());
  assert.equal(drawings.length, masters.length);
});

test("every part is drawable: absolute path data, a part name, and a stroke only with its width", () => {
  for (const { name, parts } of drawings) {
    assert.ok(parts.length > 0, name);
    for (const p of parts) {
      assert.match(p.part, /^[a-z][a-z0-9]*$/, name);
      assert.match(p.d, /^M[-0-9. MLCQAZ]+$/, name);
      assert.equal(p.stroke, p.width !== undefined, name);
    }
  }
});

test("JtIcon draws every part of every drawing, off and on, with its class, paint and opacity", async () => {
  const { JtIcon } = await loadKit("JtIcon.tsx");
  for (const { name, size, viewBox, parts } of drawings) {
    for (const on of [false, true]) {
      const html = renderToStaticMarkup(createElement(JtIcon, { name, size, on }));
      const els = html.split("<path ").slice(1);
      assert.equal(els.length, parts.length, name);
      assert.ok(html.includes(`viewBox="${viewBox.join(" ")}"`), name);
      assert.doesNotMatch(html, /style=/, "inline style is blocked by the production CSP");
      parts.forEach((p, i) => {
        const colour = p.accent === "always" || (on && p.accent === "on") ? ACCENT : "currentColor";
        const alpha = on ? (p.onAlpha ?? p.alpha) : p.alpha;
        assert.ok(els[i].includes(`class="jt-p jt-p-${p.part}" d="${p.d}"`), name);
        assert.ok(els[i].includes(`${p.stroke ? "stroke" : "fill"}="${colour}"`), `${name} ${p.part} ${on}`);
        assert.equal(els[i].includes('pathLength="1"'), p.stroke, name);
        assert.equal(els[i].match(/ opacity="([^"]*)"/)?.[1], alpha?.toString(), `${name} ${p.part} ${on}`);
      });
    }
  }
});

test("on hides the resting coat and shows the dipped one in the accent; everything else stays ink", async () => {
  const { JtIcon } = await loadKit("JtIcon.tsx");
  const part = (html: string, p: string) => html.split("<path ").find((s) => s.includes(`jt-p-${p}"`))!;
  const off = renderToStaticMarkup(createElement(JtIcon, { name: "heart" }));
  const on = renderToStaticMarkup(createElement(JtIcon, { name: "heart", on: true }));
  assert.doesNotMatch(off, /accent/);
  assert.doesNotMatch(part(off, "coatrest"), /opacity/);
  assert.match(part(off, "coat"), /opacity="0"/);
  assert.match(part(on, "coatrest"), /opacity="0"/);
  assert.match(part(on, "coat"), /opacity="1" fill="var\(--accent-jelly\)"/);
  assert.match(part(on, "body"), /stroke="currentColor"/);
  assert.match(renderToStaticMarkup(createElement(JtIcon, { name: "spot" })), /jt-p-coat"[^>]*fill="var\(--accent-jelly\)"/);
  const css = readFileSync(new URL("../src/styles/tokens.css", import.meta.url), "utf8");
  assert.match(css, /--accent-jelly: #e2264d;/);
});

test("18 px and under uses the small drawing, 19 px and over the plain one", async () => {
  const { JtIcon } = await loadKit("JtIcon.tsx");
  const icon: JtIconData = JT_ICONS.trailer;
  const at = (size: number) => (renderToStaticMarkup(createElement(JtIcon, { name: "trailer", size })).match(/<path /g) ?? []).length;
  assert.notEqual(icon.small!.parts.length, icon.parts.length);
  assert.deepEqual([12, 18, 19, 24].map(at), [icon.small!, icon.small!, icon, icon].map((d) => d.parts.length));
});

test("JtIcon is hidden from screen readers unless it has a title", async () => {
  const { JtIcon } = await loadKit("JtIcon.tsx");
  const plain = renderToStaticMarkup(createElement(JtIcon, { name: "play", size: 48, className: "big" }));
  assert.match(plain, /<svg class="jt-icon big"[^>]* width="48" height="48"[^>]* aria-hidden="true"/);
  assert.doesNotMatch(plain, /role=|<title>/);
  const titled = renderToStaticMarkup(createElement(JtIcon, { name: "play", title: "Play" }));
  assert.match(titled, /role="img" aria-label="Play"/);
  assert.match(titled, /<title>Play<\/title>/);
  assert.doesNotMatch(titled, /aria-hidden/);
});

test("the gallery shows every icon at three sizes, off and on, on both grounds, then the spots and every duration", async () => {
  const { KitGallery } = await loadKit("KitGallery.tsx");
  const html = renderToStaticMarkup(createElement(KitGallery));
  const spots = icons.filter(([, i]) => i.viewBox[2] !== 24).length;
  assert.equal((html.match(/<svg /g) ?? []).length, (icons.length - spots) * 12 + spots);
  for (const [name] of icons) assert.ok(html.includes(`<div class="jt-gallery-name">${name}</div>`), name);
  for (const [k, v] of Object.entries(JT_DURATIONS)) assert.ok(html.includes(`<dt>${k}</dt><dd>${v} ms</dd>`), k);
});
