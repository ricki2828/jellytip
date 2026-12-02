import { test } from "node:test";
import assert from "node:assert/strict";
import { describeError, failureMessage, retryLine, secondsUntil, statusOf } from "../src/lib/loadError.ts";

test("failure messages are plain sentences, never a code or an exception text", () => {
  for (const s of [0, 401, 403, 429, 500, 502, 503, 504, 418]) {
    const m = failureMessage(s);
    assert.ok(/^[A-Z][^0-9]*[.]$/.test(m), `${s}: ${m}`); // no digits, no "TypeError", ends like a sentence
    assert.ok(!/fetch|Error|status/i.test(m));
  }
  assert.equal(failureMessage(503), "The server is busy.");
  assert.equal(failureMessage(0), "The server can't be reached.");
});

test("statusOf reads an HttpError status, else 0", () => {
  assert.equal(statusOf({ status: 503 }), 503);
  assert.equal(statusOf(new TypeError("Failed to fetch")), 0);
  assert.equal(statusOf(null), 0);
  assert.equal(statusOf({ status: "x" }), 0);
});

test("the retry line counts down, rounds up, and is absent with no retry", () => {
  assert.equal(secondsUntil(null, 0), null);
  assert.equal(secondsUntil(5000, 0), 5);
  assert.equal(secondsUntil(5000, 4200), 1);
  assert.equal(secondsUntil(5000, 9000), 1); // overdue: still "now", never 0 or negative
  assert.equal(retryLine(null), null);
  assert.equal(retryLine(5), "Trying again in 5 s...");
  assert.equal(retryLine(300), "Trying again in 5 min...");
});

test("describeError: status, network failure and our own errors read differently", () => {
  assert.equal(describeError({ status: 503 }), "The server is busy.");
  assert.equal(describeError(new TypeError("Failed to fetch")), "The server can't be reached.");
  assert.equal(describeError(new Error("bad manifest")), "Something went wrong.");
  assert.equal(describeError("x"), "Something went wrong.");
});
