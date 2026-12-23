// Play on an IPTV film: from the beginning only when the server says there is no saved position. The player saves over it otherwise.
import { test } from "node:test";
import assert from "node:assert/strict";
import { registerHooks } from "node:module";
import { OPEN_MS, OpenLater } from "../src/lib/openLater.ts";
import type { SearchEntry } from "../src/lib/search.ts";

const g = globalThis as unknown as { __vod: () => Promise<{ status: number; data: unknown }> };
const none = "const no = async () => []; ";
const stub: Record<string, string> = {
  "../api/jellyfin": `${none}export { no as seasons, no as seriesEpisodesComplete };`,
  "../api/searchTask": `${none}export { no as resolveSeasonEpisode };`,
  "../api/iptv": `${none}export { no as seriesNextFor }; export const vodItem = () => globalThis.__vod();`,
};
registerHooks({
  resolve(name, ctx, next) {
    if (ctx.parentURL?.includes("/web/src/")) {
      if (stub[name]) return { url: `data:text/javascript,${encodeURIComponent(stub[name])}`, shortCircuit: true };
      if (name.startsWith(".") && !name.endsWith(".ts")) return next(`${name}.ts`, ctx);
    }
    return next(name, ctx);
  },
});
const { playPathOf, titlePath } = await import("../src/screens/searchPlay.ts");

const film = { key: "i:p1:m:17", kind: "film", source: "iptv", title: "Storm Light", iptvId: "p1:m:17", score: 1, quality: [], tech: [] } as SearchEntry;
const page = titlePath(film);
const answer = (progress: unknown) => (g.__vod = async () => ({ status: 200, data: { id: "p1:m:17", title: "Storm Light", progress } }));

test("a saved position is handed to the player; none saved plays from the start", async () => {
  answer({ position: 4800, duration: 6000 });
  assert.match(await playPathOf(film), /^\/iptv\/play\?vod=.*&resume=4800$/);
  answer(null);
  const start = await playPathOf(film);
  assert.match(start, /^\/iptv\/play\?vod=/);
  assert.doesNotMatch(start, /resume/);
});

test("the lookup failed: the film's page, never the player", async () => {
  for (const status of [0, 404, 500, 502]) {
    g.__vod = async () => ({ status, data: null });
    assert.equal(await playPathOf(film), page, String(status));
  }
});

test("no answer in 4 seconds, or a lookup that throws: the film's page", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const went: string[] = [];
  const o = new OpenLater((p) => went.push(p));
  g.__vod = () => new Promise(() => undefined);
  o.open(playPathOf(film), page);
  t.mock.timers.tick(OPEN_MS);
  g.__vod = () => Promise.reject(new Error("offline"));
  o.open(playPathOf(film), page);
  for (let i = 0; i < 10; i++) await Promise.resolve();
  assert.deepEqual(went, [page, page]);
});

test("the best match falls back to the title's page", async () => {
  const { readFileSync } = await import("node:fs");
  assert.match(readFileSync(new URL("../src/components/SearchTiles.tsx", import.meta.url), "utf8"), /opener\.open\(playPathOf\(e\), titlePath\(e\),/);
});
