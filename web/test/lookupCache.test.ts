import { test } from "node:test";
import assert from "node:assert/strict";
import {
  createLookupCache,
  HIT_TTL_MS,
  MISS_TTL_MS,
  lookupVerdict,
} from "../src/lib/lookupCache.ts";

test("one user's hit is never served to another user", async () => {
  const c = createLookupCache<string>(() => 0);
  assert.equal(await c.get("a", "10", async () => "A-provider"), "A-provider");
  assert.equal(await c.get("b", "10", async () => null), null);
  assert.equal(await c.get("a", "10", async () => "x"), "A-provider");
});

test("clear (session change/logout) drops everything", async () => {
  const c = createLookupCache<string>(() => 0);
  await c.get("a", "10", async () => "A");
  c.clear();
  assert.equal(await c.get("a", "10", async () => null), null);
});

test("hits live 10 min, misses 2 min, failures count as misses", async () => {
  let t = 0;
  const c = createLookupCache<string>(() => t);
  let n = 0;
  const load = (v: string | null) => async () => (n++, v);
  await c.get("a", "1", load("hit"));
  await new Promise((r) => setTimeout(r, 0));
  t = HIT_TTL_MS - 1;
  await c.get("a", "1", load("again"));
  assert.equal(n, 1);
  t = HIT_TTL_MS + 1;
  assert.equal(await c.get("a", "1", load(null)), null);
  assert.equal(n, 2);
  await new Promise((r) => setTimeout(r, 0));
  t += MISS_TTL_MS - 1;
  await c.get("a", "1", load("late"));
  assert.equal(n, 2);
  t += 2;
  assert.equal(await c.get("a", "1", load("late")), "late");
  assert.equal(n, 3);
  assert.equal(
    await c.get("a", "2", async () => {
      throw new Error("x");
    }),
    null,
  );
});

test("a failed lookup is not remembered as missing: the next ask goes out again", async () => {
  const c = createLookupCache<string>(() => 0);
  let n = 0;
  const flaky = async () => {
    if (n++ === 0) throw new Error("503");
    return "found";
  };
  assert.equal(await c.get("a", "1", flaky), null); // unknown for now
  assert.equal(await c.get("a", "1", flaky), "found"); // asked again, same minute
  assert.equal(n, 2);
  assert.equal(await c.get("a", "1", flaky), "found"); // the success IS remembered
  assert.equal(n, 2);
});

test("a real empty answer is still a remembered miss", async () => {
  const c = createLookupCache<string>(() => 0);
  let n = 0;
  await c.get("a", "1", async () => (n++, null));
  await new Promise((r) => setTimeout(r, 0));
  await c.get("a", "1", async () => (n++, null));
  assert.equal(n, 1);
});

test("only a 404 means missing; 5xx, network (0) and signed-out are unknown", () => {
  assert.equal(lookupVerdict(200), "ok");
  assert.equal(lookupVerdict(404), "missing");
  for (const s of [0, 401, 500, 502, 503]) assert.equal(lookupVerdict(s), "unknown");
});
