// An IPTV title's page when the provider does not answer: one sentence, soon, and no storm of retries.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { loadTitle, PROVIDER_RETRY_MS, titleFailure, titleRetry } from "../src/lib/titleLoad.ts";

test("a silent provider is said at once and asked once more", () => {
  assert.deepEqual(titleRetry(502, "provider_error", 0), { wait: PROVIDER_RETRY_MS, show: true });
  assert.deepEqual(titleRetry(502, "provider_error", 1), { wait: null, show: true });
});

test("a refused login is never asked again by itself", () => {
  assert.deepEqual(titleRetry(502, "provider_auth", 0), { wait: null, show: true });
});

test("our own server's faults keep their three quiet retries", () => {
  assert.deepEqual([0, 1, 2, 3].map((n) => titleRetry(503, null, n)), [1000, 2000, 4000].map((wait) => ({ wait, show: false }) as { wait: number | null; show: boolean }).concat({ wait: null, show: true }));
  assert.deepEqual(titleRetry(0, "network", 0), { wait: 1000, show: false });
  assert.deepEqual(titleRetry(401, "signed_out", 0), { wait: null, show: true });
});

test("the sentence says whose fault it is and that the place is kept", () => {
  assert.equal(titleFailure(502, "provider_error"), "Your IPTV provider isn't answering right now. Any place you had is kept. Try again in a minute.");
  assert.match(titleFailure(502, "provider_auth"), /refused the login.*Any place you had is kept/);
  assert.equal(titleFailure(503), "The server is busy.");
  assert.equal(titleFailure(0, "network"), "The server can't be reached.");
});

test("a provider that answered without episodes is not called silent, and is not asked again by itself", () => {
  assert.deepEqual(titleRetry(502, "provider_empty", 0), { wait: null, show: true });
  assert.equal(titleFailure(502, "provider_empty"), "Your IPTV provider has no episodes for this show right now.");
  assert.equal(titleFailure(502, "provider_empty", true), "Your IPTV provider didn't send this title.");
});

test("a code from a newer server never blames the provider", () => {
  assert.equal(titleFailure(502, "provider_something_new"), "This couldn't be loaded right now. Try again in a minute.");
});

test("the page uses both, and a show without episodes says so", () => {
  const page = readFileSync(new URL("../src/screens/iptv/IptvDetails.tsx", import.meta.url), "utf8");
  assert.match(page, /return loadTitle\(/, "the effect hands back the stop");
  assert.match(page, /retrying && <p[^>]*>Trying again now/);
  assert.match(page, /!want\) return noEpisodes \? flashNote\(NO_EPISODES\)/, "Play in Ways to watch is not a dead button");
  assert.match(page, /noEpisodes && \([\s\S]{0,200}<LoadError inline[^>]*NO_EPISODES/);
});

const settle = () => new Promise<void>((r) => setImmediate(r));
function page(answers: { status: number; data: { code?: string } | null }[]) {
  const seen: string[] = [];
  let asks = 0;
  const stop = loadTitle(async () => answers[Math.min(asks++, answers.length - 1)], {
    answer: (a) => seen.push(`answer ${a.status}`),
    failed: (_m, at) => seen.push(at == null ? "failed" : "failed, asks again"),
    again: () => seen.push("again"),
  });
  return { seen, stop, asks: () => asks };
}
const SILENT = { status: 502, data: { code: "provider_error" } };

test("the countdown ends when the repeat goes out, and the answer replaces it", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  const p = page([SILENT, { status: 200, data: {} }]);
  await settle();
  assert.deepEqual(p.seen, ["failed, asks again"]);
  t.mock.timers.tick(PROVIDER_RETRY_MS);
  assert.deepEqual(p.seen, ["failed, asks again", "again"]);
  await settle();
  assert.deepEqual(p.seen, ["failed, asks again", "again", "answer 200"]);
});

test("leaving the page stops the waiting repeat", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  const p = page([SILENT]);
  await settle();
  p.stop();
  t.mock.timers.tick(60_000);
  await settle();
  assert.equal(p.asks(), 1);
  assert.deepEqual(p.seen, ["failed, asks again"]);
});

test("an answer that lands after leaving does nothing", async () => {
  const p = page([{ status: 200, data: {} }]);
  p.stop();
  await settle();
  assert.deepEqual(p.seen, []);
});
