import { test } from "node:test";
import assert from "node:assert/strict";
import { shortLived, backoffMs, classifyStatus, stopPositionSec } from "../src/lib/retry.ts";

test("backoff doubles from 5 s to a 5 min cap", () => {
  assert.deepEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 100].map(backoffMs), [5000, 10000, 20000, 40000, 80000, 160000, 300000, 300000, 300000, 300000]);
  assert.equal(backoffMs(0), 5000);
});

test("only 404/501 is final; everything else is retried", () => {
  assert.equal(classifyStatus(200), "ok");
  assert.equal(classifyStatus(404), "missing");
  assert.equal(classifyStatus(501), "missing");
  for (const s of [0, 401, 403, 429, 500, 502, 503, 504]) assert.equal(classifyStatus(s), "retry", String(s));
});

test("stop position: last known position wins over a detached element's 0", () => {
  assert.equal(stopPositionSec(0, 1234), 1234);
  assert.equal(stopPositionSec(undefined, 1234), 1234);
  assert.equal(stopPositionSec(null, 1234), 1234);
  assert.equal(stopPositionSec(NaN, 55), 55);
  assert.equal(stopPositionSec(300, 200), 300);
  assert.equal(stopPositionSec(0, 0), 0); // truly at 0
  assert.equal(stopPositionSec(undefined, undefined), null); // unknown, not 0
});

test("a channel pool is short-lived when incomplete, including a failed IPTV part", () => {
  assert.equal(shortLived({ pending: 0, settled: true }), false);
  assert.equal(shortLived({ pending: 3, settled: true }), true);
  assert.equal(shortLived({ pending: 0, settled: false }), true);
  assert.equal(shortLived({ pending: 0, settled: true, failed: true }), true);
});
