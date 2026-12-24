// An IPTV title's page when the provider does not answer: one sentence, soon, and no storm of retries.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PROVIDER_RETRY_MS, titleFailure, titleRetry } from "../src/lib/titleLoad.ts";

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
  assert.equal(titleFailure(502, "provider_error"), "Your IPTV provider isn't answering right now. Your place is saved. Try again in a minute.");
  assert.match(titleFailure(502, "provider_auth"), /refused the login.*Your place is saved/);
  assert.equal(titleFailure(503), "The server is busy.");
  assert.equal(titleFailure(0, "network"), "The server can't be reached.");
});

test("the page uses both, and a show without episodes says so", () => {
  const page = readFileSync(new URL("../src/screens/iptv/IptvDetails.tsx", import.meta.url), "utf8");
  assert.match(page, /titleRetry\(status, code, n\)/);
  assert.match(page, /failed\(a\.status, a\.data\?\.code\)/);
  assert.match(page, /!want\) return noEpisodes \? flashNote\(NO_EPISODES\)/, "Play in Ways to watch is not a dead button");
  assert.match(page, /noEpisodes && \([\s\S]{0,200}<LoadError inline[^>]*NO_EPISODES/);
});
