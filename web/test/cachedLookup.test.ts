// The companion lookup cache: remember only successes and real 404s, never a failure; one request in flight per key.
import { test } from "node:test";
import assert from "node:assert/strict";
import { makeCached } from "../src/lib/cachedLookup.ts";

const CANCELLED = Symbol("c");
function env(extra: Partial<Parameters<typeof makeCached>[0]> = {}) {
  let gen = 0;
  let t = 1_000_000;
  const resets: (() => void)[] = [];
  const e = {
    generation: () => gen,
    onReset: (fn: () => void) => void resets.push(fn),
    pump: () => {},
    cancelled: CANCELLED,
    priorityHigh: 1,
    now: () => t,
    statusOf: (_p: string): number | undefined => undefined,
    ...extra,
  };
  return { e, tick: (ms: number) => (t += ms), session: () => (gen++, resets.forEach((r) => r())) };
}

test("a failure is not remembered as missing: after the short wait the server is asked again and a success is stored", async () => {
  const { e, tick } = env();
  let calls = 0;
  let up = false;
  const c = makeCached(e)<string>(async () => (calls++, up ? "ok" : null));
  assert.equal(await c.get("k"), null);
  up = true;
  tick(2100); // the 2 s wait, not 60 s
  assert.equal(await c.get("k"), "ok");
  assert.equal(calls, 2);
  assert.equal(await c.get("k"), "ok"); // a success IS remembered
  assert.equal(calls, 2);
});

test("a failure never becomes permanent: asked again after 1 s of waiting is refused, after 70 s it goes out", async () => {
  const { e, tick } = env();
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null));
  await c.get("k");
  tick(1000);
  await c.get("k");
  assert.equal(calls, 1);
  tick(70_000);
  await c.get("k");
  assert.equal(calls, 2);
});

test("concurrent callers still share ONE request (the de-dupe stays), failure or not", async () => {
  const { e, tick } = env();
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, await new Promise((r) => setTimeout(r, 5)), null));
  const [a, b, d] = await Promise.all([c.get("k"), c.get("k"), c.get("k", { priority: "high" })]);
  assert.deepEqual([a, b, d], [null, null, null]);
  assert.equal(calls, 1);
  tick(2100);
  await c.get("k"); // after the shared answer and the short wait a new caller asks again
  assert.equal(calls, 2);
});

test("a real 404 is remembered (nothing to retry); a 5xx for the same key is not", async () => {
  const status = { v: 404 };
  const { e, tick } = env({ statusOf: () => status.v } as never);
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null), () => "/p");
  assert.equal(await c.get("k"), null);
  assert.equal(await c.get("k"), null);
  assert.equal(calls, 1, "404 remembered");
  const d = makeCached(e)<string>(async () => (calls++, null), () => "/q");
  status.v = 503;
  calls = 0;
  await d.get("k");
  await d.get("k");
  assert.equal(calls, 1, "inside the short wait");
  tick(2100);
  await d.get("k");
  assert.equal(calls, 2, "503 is asked again after it, never remembered as missing");
});

test("a person switch drops everything, including a remembered 404", async () => {
  const status = { v: 404 };
  const { e, session } = env({ statusOf: () => status.v } as never);
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null), () => "/p");
  await c.get("k");
  session();
  await c.get("k");
  assert.equal(calls, 2);
});

test("an answer for the previous person is dropped, never stored", async () => {
  const { e, session } = env();
  let release!: (v: string) => void;
  const c = makeCached(e)<string>(() => new Promise((r) => (release = r)));
  const p = c.get("k");
  session();
  release("old person's data");
  assert.equal(await p, null);
  let calls = 0;
  const d = makeCached(e)<string>(async () => (calls++, "x"));
  assert.equal(await d.get("k"), "x");
  assert.equal(calls, 1);
});

test("per-key back-off: after a failure the key is not asked again for 2 s, then 4 s ... capped at 30 s, no request while it runs", async () => {
  const { e, tick } = env();
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null));
  await c.get("k"); // fail 1: wait 2 s
  assert.equal(calls, 1);
  assert.equal(await c.get("k"), null);
  tick(1900);
  await c.get("k");
  assert.equal(calls, 1, "inside the 2 s window: no request");
  tick(200);
  await c.get("k"); // fail 2: wait 4 s
  assert.equal(calls, 2);
  tick(3900);
  await c.get("k");
  assert.equal(calls, 2);
  tick(200);
  await c.get("k"); // fail 3: 8 s
  assert.equal(calls, 3);
  for (let i = 0; i < 6; i++) {
    tick(31_000);
    await c.get("k");
  }
  assert.equal(calls, 9, "capped at 30 s: one request per 30 s at most");
  tick(29_000);
  await c.get("k");
  assert.equal(calls, 9);
  tick(2000);
  await c.get("k");
  assert.equal(calls, 10);
});

test("back-off is per key and a success clears it", async () => {
  const { e, tick } = env();
  const up = { v: false };
  const calls: string[] = [];
  const c = makeCached(e)<string>(async (k) => (calls.push(k), up.v ? "ok" : null));
  await c.get("a");
  await c.get("b"); // another key is not held back by a's failure
  assert.deepEqual(calls, ["a", "b"]);
  up.v = true;
  tick(2100);
  assert.equal(await c.get("a"), "ok");
  assert.equal(await c.get("a"), "ok"); // success remembered
  up.v = false;
  const d = makeCached(e)<string>(async (k) => (calls.push("d" + k), null));
  await d.get("x");
  tick(2100);
  await d.get("x"); // fail 2 would wait 4 s
  const n = calls.length;
  tick(2100); // 2.1 s after fail 2: still held
  await d.get("x");
  assert.equal(calls.length, n);
});

test("forget() (an explicit Try again) and clear() and a person switch drop the back-off: the next get sends", async () => {
  const { e, session } = env();
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null));
  await c.get("k");
  await c.get("k");
  assert.equal(calls, 1);
  c.forget("k");
  await c.get("k");
  assert.equal(calls, 2);
  c.clear();
  await c.get("k");
  assert.equal(calls, 3);
  session();
  await c.get("k");
  assert.equal(calls, 4);
});

test("a key in back-off is never filed as not-found (a later 404 answer is what files it)", async () => {
  const status: { v: number | undefined } = { v: 503 };
  const { e, tick } = env({ statusOf: () => status.v } as never);
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null), () => "/p");
  await c.get("k");
  await c.get("k"); // in back-off: no request, and no 404 filed from the old status
  status.v = 404;
  await c.get("k");
  assert.equal(calls, 1);
  tick(2100);
  await c.get("k"); // now a real 404 answer
  assert.equal(calls, 2);
  tick(60_000);
  await c.get("k");
  assert.equal(calls, 2, "a 404 is remembered");
});

test("a 404 is remembered for 5 minutes, not for the whole session", async () => {
  const { e, tick } = env({ statusOf: () => 404 } as never);
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null), () => "/p");
  await c.get("k");
  tick(4 * 60_000);
  await c.get("k");
  assert.equal(calls, 1);
  tick(61_000);
  await c.get("k");
  assert.equal(calls, 2, "asked again after 5 minutes");
});
