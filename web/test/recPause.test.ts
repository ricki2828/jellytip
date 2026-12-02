import { test } from "node:test";
import assert from "node:assert/strict";
import { recPause } from "../src/lib/recPause.ts";

const ok = { usedGb: 10, capGb: 50, freeGb: 80, minFreeGb: 40, canRecord: true, reason: null };

test("nothing to say while recording works or nothing is known", () => {
  assert.equal(recPause(ok), null);
  assert.equal(recPause(null), null);
  assert.equal(recPause(undefined), null);
});

test("low disk: plain words with the numbers, never the server's reason text", () => {
  const p = recPause({ ...ok, freeGb: 32, canRecord: false, reason: "seedbox has 32 GB free (< 40 GB floor)" });
  assert.ok(p);
  assert.equal(p.line, "Recording is paused: the server is low on space. It has about 32 GB free and needs 40 GB.");
  assert.ok(!/seedbox|floor/.test(p.line));
  assert.equal(p.button, "Record (paused)");
  assert.equal(p.skipped, null); // the field is absent today: nothing shown
});

test("the size cap and an unreadable quota have their own sentences", () => {
  assert.match(recPause({ ...ok, usedGb: 50, canRecord: false })!.line, /size limit/);
  assert.match(recPause({ usedGb: 1, capGb: 50, canRecord: false, reason: "seedbox quota unavailable" })!.line, /can't check its free space/);
});

test("the optional skipped-for-space field is shown only when the server sends it", () => {
  const base = { ...ok, freeGb: 32, canRecord: false };
  assert.equal(recPause({ ...base, skippedForSpace: { count: 0 } })!.skipped, null);
  assert.equal(recPause({ ...base, skippedForSpace: { count: 1 } })!.skipped, "1 auto-recording skipped for space.");
  assert.match(recPause({ ...base, skippedForSpace: { count: 9, since: 1761955200 } })!.skipped!, /^9 auto-recordings skipped for space since \d+ \w+\.$/);
});
