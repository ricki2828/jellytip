import { test } from "node:test";
import assert from "node:assert/strict";
import { partitionProgress, readableBy } from "../src/lib/offlineProgress.ts";

const e = (itemId: string, uid?: string) => ({ itemId, uid });

test("sync pushes only the signed-in person's entries; legacy ones are dropped; others' kept", () => {
  const all = [e("1", "A"), e("2", "B"), e("3"), e("4", "A")];
  const r = partitionProgress(all, "A");
  assert.deepEqual(r.mine.map((x) => x.itemId), ["1", "4"]);
  assert.deepEqual(r.drop.map((x) => x.itemId), ["3"]);
  assert.deepEqual(partitionProgress(all, "B").mine.map((x) => x.itemId), ["2"]);
  assert.deepEqual(partitionProgress(all, "").mine, []); // nobody signed in: nothing is pushed
});

test("a position is read only by who recorded it", () => {
  assert.equal(readableBy(e("1", "A"), "A"), true);
  assert.equal(readableBy(e("1", "A"), "B"), false);
  assert.equal(readableBy(e("1"), "A"), false);
  assert.equal(readableBy(null, "A"), false);
  assert.equal(readableBy(e("1", "A"), ""), false);
});
