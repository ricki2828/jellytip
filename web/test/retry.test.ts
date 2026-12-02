import { test } from "node:test";
import assert from "node:assert/strict";
import { backoffMs, busyClosingDelay, classifyStatus, isBusyClosing, stopPositionSec } from "../src/lib/retry.ts";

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

test("busy_closing is a 503 with that code only", () => {
  assert.equal(isBusyClosing(503, { error: "busy_closing" }), true);
  assert.equal(isBusyClosing(503, "busy_closing"), true);
  assert.equal(isBusyClosing(503, { error: "lookup_failed" }), false);
  assert.equal(isBusyClosing(409, { error: "busy_closing" }), false);
  assert.equal(isBusyClosing(503, null), false);
});

test("busy_closing retries are 1 s, 2 s, 4 s then stop", () => {
  assert.deepEqual([0, 1, 2, 3, 4].map(busyClosingDelay), [1000, 2000, 4000, null, null]);
  assert.equal(busyClosingDelay(-1), null);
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
