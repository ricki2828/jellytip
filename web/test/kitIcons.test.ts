// jtkit: the generated icon data, JtIcon's markup and the gallery. The generator has its own tests in design/kit.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync } from "node:fs";
import { createRequire } from "node:module";
import { rolldown } from "rolldown";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { JT_ICONS, JT_ICON_NAMES, type JtIconData } from "../src/kit/icons.gen.ts";
import { JT_DURATIONS } from "../src/kit/tokens.gen.ts";

/** Bundle a .tsx (node cannot run JSX); the stylesheet it imports is left out. */
async function load(file: string): Promise<Record<string, any>> {
  const bundle = await rolldown({
    input: new URL(`../src/kit/${file}`, import.meta.url).pathname,
    external: ["react", "react/jsx-runtime"],
    transform: { jsx: { runtime: "automatic" } },
    plugins: [{ name: "no-css", load: (id) => (id.endsWith(".css") ? { code: "", moduleType: "js" } : null) }],
  });
  const result = await bundle.generate({ format: "cjs" });
  await bundle.close();
  const module = { exports: {} as Record<string, any> };
  new Function("require", "module", "exports", result.output[0].code)(createRequire(import.meta.url), module, module.exports);
  return module.exports;
}

const icons = Object.entries(JT_ICONS) as [string, JtIconData][];

test("there is one icon per master", () => {
  const masters = readdirSync(new URL("../../design/kit/icons/", import.meta.url)).filter((f) => f.endsWith(".svg"));
  assert.deepEqual([...JT_ICON_NAMES].sort(), masters.map((f) => f.slice(0, -4)).sort());
});

test("every part is drawable: absolute path data, a part name, and a stroke only with its width", () => {
  for (const [name, icon] of icons) {
    assert.ok(icon.parts.length > 0, name);
    for (const p of icon.parts) {
      assert.match(p.part, /^[a-z][a-z0-9]*$/, name);
      assert.match(p.d, /^M[-0-9. MLCQAZ]+$/, name);
      assert.equal(p.stroke, p.width !== undefined, name);
    }
  }
});

test("JtIcon draws every part of every icon, with its class and paint", async () => {
  const { JtIcon } = await load("JtIcon.tsx");
  for (const [name, icon] of icons) {
    const html = renderToStaticMarkup(createElement(JtIcon, { name }));
    assert.equal((html.match(/<path /g) ?? []).length, icon.parts.length, name);
    assert.match(html, new RegExp(`viewBox="${icon.viewBox.join(" ")}"`));
    assert.doesNotMatch(html, /style=/, "inline style is blocked by the production CSP");
    for (const p of icon.parts) {
      const el = html.split("<path ").find((s) => s.includes(` d="${p.d}"`))!;
      assert.ok(el.includes(`class="jt-p jt-p-${p.part}"`), name);
      assert.equal(el.includes('stroke="currentColor"'), p.stroke, name);
      assert.equal(el.includes('fill="currentColor"'), !p.stroke, name);
      assert.equal(el.includes('pathLength="1"'), p.stroke, name);
    }
  }
});

test("JtIcon is hidden from screen readers unless it has a title", async () => {
  const { JtIcon } = await load("JtIcon.tsx");
  const plain = renderToStaticMarkup(createElement(JtIcon, { name: "play", size: 48, className: "big" }));
  assert.match(plain, /<svg class="jt-icon big"[^>]* width="48" height="48"[^>]* aria-hidden="true"/);
  assert.doesNotMatch(plain, /role=|<title>/);
  const titled = renderToStaticMarkup(createElement(JtIcon, { name: "play", title: "Play" }));
  assert.match(titled, /role="img" aria-label="Play"/);
  assert.match(titled, /<title>Play<\/title>/);
  assert.doesNotMatch(titled, /aria-hidden/);
});

test("the gallery shows every icon four times, with its name, and every duration", async () => {
  const { KitGallery } = await load("KitGallery.tsx");
  const html = renderToStaticMarkup(createElement(KitGallery));
  assert.equal((html.match(/<svg /g) ?? []).length, icons.length * 4);
  for (const [name] of icons) assert.ok(html.includes(`<div class="jt-gallery-name">${name}</div>`), name);
  for (const [k, v] of Object.entries(JT_DURATIONS)) assert.ok(html.includes(`<dt>${k}</dt><dd>${v} ms</dd>`), k);
});
