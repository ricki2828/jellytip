// The companion lookup cache: remember only successes and real 404s, never a failure; one request in flight per key.
import { test } from "node:test";
import assert from "node:assert/strict";
import { makeCached } from "../src/lib/cachedLookup.ts";

const CANCELLED = Symbol("c");
function env(extra: Partial<Parameters<typeof makeCached>[0]> = {}) {
  let gen = 0;
  const resets: (() => void)[] = [];
  const e = {
    generation: () => gen,
    onReset: (fn: () => void) => void resets.push(fn),
    pump: () => {},
    cancelled: CANCELLED,
    priorityHigh: 1,
    statusOf: (_p: string): number | undefined => undefined,
    ...extra,
  };
  return { e, tick: (_ms: number) => {}, session: () => (gen++, resets.forEach((r) => r())) };
}

test("a failure is not remembered: the very next get asks the server again", async () => {
  const { e } = env();
  let calls = 0;
  let up = false;
  const c = makeCached(e)<string>(async () => (calls++, up ? "ok" : null));
  assert.equal(await c.get("k"), null);
  up = true;
  assert.equal(await c.get("k"), "ok"); // no 60 s wait
  assert.equal(calls, 2);
  assert.equal(await c.get("k"), "ok"); // a success IS remembered
  assert.equal(calls, 2);
});

test("a failure is not remembered even a minute later or for an explicit retry", async () => {
  const { e, tick } = env();
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, null));
  await c.get("k");
  tick(1000);
  await c.get("k");
  tick(70_000);
  await c.get("k");
  assert.equal(calls, 3);
});

test("concurrent callers still share ONE request (the de-dupe stays), failure or not", async () => {
  const { e } = env();
  let calls = 0;
  const c = makeCached(e)<string>(async () => (calls++, await new Promise((r) => setTimeout(r, 5)), null));
  const [a, b, d] = await Promise.all([c.get("k"), c.get("k"), c.get("k", { priority: "high" })]);
  assert.deepEqual([a, b, d], [null, null, null]);
  assert.equal(calls, 1);
  await c.get("k"); // after the shared answer a new caller asks again
  assert.equal(calls, 2);
});

test("a real 404 is remembered (nothing to retry); a 5xx for the same key is not", async () => {
  const status = { v: 404 };
  const { e } = env({ statusOf: () => status.v } as never);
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
  assert.equal(calls, 2, "503 is asked again");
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
