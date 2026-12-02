import { test } from "node:test";
import assert from "node:assert/strict";
import { dropLegacySignals, LEGACY_SIGNALS_KEY, readSignals, signalsKey, writeSignals, type KV } from "../src/lib/signalsStore.ts";

const mem = (): KV & { m: Map<string, string> } => {
  const m = new Map<string, string>();
  return { m, getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) };
};

test("signals are per person: B never reads A's", () => {
  const s = mem();
  writeSignals(s, "userA", { x: { thumb: 1 }, y: { notInterested: true } });
  assert.deepEqual(readSignals(s, "userB"), {});
  assert.deepEqual(readSignals(s, "userA"), { x: { thumb: 1 }, y: { notInterested: true } });
  writeSignals(s, "userB", { z: { thumb: -1 } });
  assert.deepEqual(readSignals(s, "userA").z, undefined);
});

test("no person: nothing read, nothing written", () => {
  const s = mem();
  writeSignals(s, "", { x: { thumb: 1 } });
  writeSignals(s, null, { x: { thumb: 1 } });
  assert.equal(s.m.size, 0);
  assert.deepEqual(readSignals(s, undefined), {});
  assert.equal(signalsKey(""), null);
});

test("the old shared key is dropped and never read; corrupt data reads empty", () => {
  const s = mem();
  s.setItem(LEGACY_SIGNALS_KEY, JSON.stringify({ x: { thumb: 1 } }));
  assert.deepEqual(readSignals(s, "userA"), {});
  dropLegacySignals(s);
  assert.equal(s.getItem(LEGACY_SIGNALS_KEY), null);
  s.setItem(signalsKey("userA")!, "{not json");
  assert.deepEqual(readSignals(s, "userA"), {});
  s.setItem(signalsKey("userA")!, "[1]");
  assert.deepEqual(readSignals(s, "userA"), {});
});

test("bounded to the newest entries", () => {
  const s = mem();
  const big: Record<string, { thumb: 1 }> = {};
  for (let i = 0; i < 12; i++) big["k" + i] = { thumb: 1 };
  writeSignals(s, "userA", big, 5);
  assert.deepEqual(Object.keys(readSignals(s, "userA")), ["k7", "k8", "k9", "k10", "k11"]);
});

test("an in-flight action belongs to the person who started it", async () => {
  const { sameOwner } = await import("../src/lib/signalsStore.ts");
  assert.equal(sameOwner("a", "a"), true);
  assert.equal(sameOwner("a", "b"), false); // switched while it was in flight
  assert.equal(sameOwner("a", ""), false); // signed out
  assert.equal(sameOwner("", ""), false);
  assert.equal(sameOwner(undefined, undefined), false);
});
